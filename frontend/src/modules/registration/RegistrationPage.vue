<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { createIdbCounterStore } from '../../core/offline/counterStore'
import { device } from '../../core/offline/device'
import { createTempNumberGenerator, PATIENT_TEMP_SPEC } from '../../core/offline/tempNumber'
import { useOfflineAction } from '../../core/offline/useOfflineAction'
import { useOnline } from '../../core/useOnline'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import {
  createRegistrationApi,
  type DuplicateMatch,
  type Registration,
  type RegistrationApi,
} from './api'
import {
  ALLERGY_STATUSES,
  LANGUAGES,
  PATIENT_TYPES,
  PREVIEW_DELAY_MS,
  SIGNERS,
  STEPS,
  emptyAllergy,
  emptyForm,
  labelKeyOf,
  missingFields,
  stepOfField,
  toPreview,
  toRequest,
} from './form'

const props = defineProps<{ api?: RegistrationApi; referenceApi?: ReferenceDataApi }>()
const api = props.api ?? createRegistrationApi()
const refApi = props.referenceApi ?? createReferenceDataApi()
const { t, te } = useI18n()
const auth = useAuthStore()
const canViewPatient = computed(() => auth.has('patient.view'))
// Walk-in loads the patient it is given, so it needs both.
const canIssueToken = computed(() => canViewPatient.value && auth.has('appointment.manage'))

const lists = {
  title: useReferenceList('title', refApi),
  gender: useReferenceList('gender', refApi),
  referral: useReferenceList('referral_source', refApi),
  city: useReferenceList('city', refApi),
  relationship: useReferenceList('relationship', refApi),
  allergyType: useReferenceList('allergy_type', refApi),
  severity: useReferenceList('allergy_severity', refApi),
}
const listsFailed = computed(() => Object.values(lists).some((l) => l.failed.value))
const reloadLists = () =>
  Object.values(lists)
    .filter((l) => l.failed.value)
    .forEach((l) => void l.reload())

const options = (values: readonly string[], group: string) =>
  values.map((value) => ({ value, title: t(`registration.${group}.${value}`) }))

interface Problem {
  field: string
  messageKey: string
}

const form = ref(emptyForm())
const step = ref(0)
const problems = ref<Problem[]>([])
const error = ref<string | null>(null)
const busy = ref(false)
const saved = ref<Registration | null>(null)
/** The temporary number of a registration waiting to upload (AHMS-250). */
const queued = ref<string | null>(null)

const online = useOnline()
const outbox = useOfflineAction<unknown>({
  mode: 'OFFLINE_OK',
  entity: 'patient',
  type: 'patient.register',
})
/** An offline session has no server token, whatever the browser says about the network. */
const offline = computed(() => !online.value || auth.offline)
/** No answer at all, or a proxy saying the server cannot be reached. A server error is shown, never queued. */
const NO_ANSWER = [0, 502, 503, 504]
const unanswered = (e: unknown) => e instanceof ApiRequestError && NO_ANSWER.includes(e.status)
const cannotSave = computed(() => offline.value && !outbox.allowed.value)
const today = new Date().toLocaleDateString('en-CA') // yyyy-MM-dd in local time

const fieldLabel = (field: string) => t(`registration.field.${labelKeyOf(field)}`)
const problemText = (p: Problem) =>
  `${fieldLabel(p.field)}: ${t(te(p.messageKey) ? p.messageKey : 'validation.invalid')}`

/** Shows what a step still needs; true when it needs nothing. */
function check(index: number): boolean {
  const missing = missingFields(index, form.value, today)
  problems.value = missing.map((field) => ({ field, messageKey: 'validation.NotNull' }))
  if (missing.length) step.value = index
  return missing.length === 0
}

function next() {
  error.value = null
  if (check(step.value)) step.value++
}

function back() {
  problems.value = []
  error.value = null
  step.value--
}

/** Saves to the outbox, to be uploaded when the server can be reached. */
async function queueForUpload() {
  if (!device.value) return
  const numbers = createTempNumberGenerator(device.value.shortName, createIdbCounterStore())
  const tempNumber = await numbers.next('PATIENT', PATIENT_TEMP_SPEC)
  const done = await outbox.run({ tempNumber, quick: false, registration: toRequest(form.value) })
  if (!done) return
  queued.value = tempNumber
  matches.value = []
}

/**
 * Directly while the server answers, so its field errors can still be corrected; otherwise through the outbox. A
 * reply lost after the server saved makes a second record, which the duplicate check on upload flags.
 */
async function register() {
  if (!offline.value) {
    const author = auth.user?.id
    try {
      saved.value = await api.register(toRequest(form.value))
      matches.value = []
      return
    } catch (e) {
      // On a shared computer someone else may have signed in meanwhile; this is not theirs to upload.
      if (!unanswered(e) || !outbox.allowed.value || auth.user?.id !== author) throw e
    }
  }
  await queueForUpload()
}

async function save() {
  if (busy.value || cannotSave.value) return
  error.value = null
  if (!STEPS.every((_, i) => check(i))) return
  busy.value = true
  try {
    await register()
  } catch (e) {
    const fields = e instanceof ApiRequestError ? e.apiError.fieldErrors : []
    if (fields.length) {
      problems.value = fields
      step.value = Math.min(...fields.map((f) => stepOfField(f.field)))
    } else {
      error.value = t(e instanceof ApiRequestError ? e.apiError.messageKey : 'error.unknown')
    }
  } finally {
    busy.value = false
  }
}

function registerAnother() {
  form.value = emptyForm()
  step.value = 0
  problems.value = []
  saved.value = null
  queued.value = null
}

const matches = ref<DuplicateMatch[]>([])
const previewFailed = ref(false)
let timer: ReturnType<typeof setTimeout> | undefined
/** Counts every change; an answer for older input is dropped. */
let previewSeq = 0

watch(
  () => [JSON.stringify(toPreview(form.value)), online.value] as const,
  () => {
    clearTimeout(timer)
    const seq = ++previewSeq
    const body = toPreview(form.value)
    previewFailed.value = false
    // Matches for older input must not stay when no new lookup can replace them.
    if (!body || !online.value) matches.value = []
    if (!body || !online.value || saved.value || queued.value) return
    timer = setTimeout(async () => {
      try {
        const found = await api.previewDuplicates(body)
        if (seq === previewSeq) matches.value = found
      } catch {
        if (seq !== previewSeq) return
        matches.value = []
        previewFailed.value = true
      }
    }, PREVIEW_DELAY_MS)
  },
)

const reasonLabel = (key: string) =>
  te(`duplicates.reason.${key}`) ? t(`duplicates.reason.${key}`) : key

/** What was entered on the earlier steps, as it reads on screen, for a check before saving. */
const review = computed(() => {
  const f = form.value
  const request = toRequest(f)
  const title = (items: { value: string; title: string }[], value: string | null) =>
    items.find((i) => i.value === value)?.title ?? value
  const choice = (group: string, value: string | null) =>
    value ? t(`registration.${group}.${value}`) : null
  const rows: [string, string | number | null][] = [
    ['titleCode', title(lists.title.options.value, f.titleCode)],
    ['firstName', request.firstName],
    ['lastName', request.lastName],
    ['sexCode', title(lists.gender.options.value, f.sexCode)],
    ['dateOfBirth', request.dateOfBirth],
    ['ageYears', request.ageYears],
    ['nic', request.nic],
    ['referredByCode', title(lists.referral.options.value, f.referredByCode)],
    ['mobile', request.mobile],
    ['otherPhone', request.otherPhone],
    ['email', request.email],
    ['address', request.address],
    ['cityCode', title(lists.city.options.value, f.cityCode)],
    ['language', choice('language', f.language)],
    ['contactName', request.emergencyContact.name],
    ['relationshipCode', title(lists.relationship.options.value, f.relationshipCode)],
    ['contactPhone', request.emergencyContact.phone],
    ['patientType', choice('patientType', f.patientType)],
    ['allergyStatus', choice('allergy', f.allergyStatus)],
    ...request.allergies.map((a): [string, string] => [
      'substance',
      [
        a.substance,
        title(lists.allergyType.options.value, a.allergyTypeCode),
        title(lists.severity.options.value, a.severityCode),
        a.reaction,
      ]
        .filter(Boolean)
        .join(', '),
    ]),
  ]
  return rows.filter(([, value]) => value !== null && value !== '')
})

const setDateOfBirth = (value: string) => {
  form.value.dateOfBirth = value
  form.value.age = ''
}
const setAge = (value: string) => {
  form.value.age = value
  form.value.dateOfBirth = ''
}

onBeforeUnmount(() => {
  clearTimeout(timer)
  previewSeq++
})
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('registration.title') }}</h1>
  <v-alert v-if="offline" type="warning" class="mb-4" data-test="offline">{{
    t(cannotSave ? 'registration.offline' : 'registration.offlineQueue')
  }}</v-alert>

  <v-card v-if="saved" class="pa-4">
    <p class="text-h6 mb-4" data-test="pid">{{ t('registration.done', { pid: saved.pid }) }}</p>
    <p class="mb-2">{{ t('registration.notYet') }}</p>
    <div class="d-flex flex-wrap ga-2">
      <v-btn
        :disabled="!canIssueToken"
        :to="canIssueToken ? { name: 'walk-in', query: { patient: saved.id } } : undefined"
        data-test="token"
        >{{ t('registration.issueToken') }}</v-btn
      >
      <v-btn disabled data-test="appointment">{{ t('registration.bookAppointment') }}</v-btn>
      <v-btn
        :disabled="!canViewPatient"
        :to="canViewPatient ? { name: 'patient-profile', params: { id: saved.id } } : undefined"
        data-test="profile"
        >{{ t('registration.openProfile') }}</v-btn
      >
      <v-btn color="primary" data-test="another" @click="registerAnother">{{
        t('registration.another')
      }}</v-btn>
    </div>
  </v-card>

  <v-card v-else-if="queued" class="pa-4">
    <p class="text-h6 mb-2" data-test="queued">
      {{ t('registration.queued', { number: queued }) }}
    </p>
    <p class="mb-4">{{ t('registration.queuedNote') }}</p>
    <v-btn color="primary" data-test="another" @click="registerAnother">{{
      t('registration.another')
    }}</v-btn>
  </v-card>

  <template v-else>
    <p class="mb-4">
      {{ t('registration.stepOf', { step: step + 1, total: STEPS.length }) }}:
      <strong>{{ t(`registration.step.${STEPS[step]}`) }}</strong>
    </p>

    <v-alert v-if="listsFailed" type="error" class="mb-4">
      {{ t('registration.listsFailed') }}
      <v-btn variant="outlined" size="small" data-test="retry-lists" @click="reloadLists">{{
        t('registration.retry')
      }}</v-btn>
    </v-alert>
    <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>
    <v-alert v-if="problems.length" type="error" class="mb-4" data-test="problems">
      <div v-for="p in problems" :key="p.field">{{ problemText(p) }}</div>
    </v-alert>

    <v-alert v-if="matches.length" type="warning" class="mb-4" data-test="duplicates">
      <strong>{{ t('registration.possibleDuplicates') }}</strong>
      <div v-for="m in matches" :key="m.pid">
        {{ m.pid }}: {{ m.firstName }} {{ m.lastName }}. {{ t('duplicates.score') }}
        {{ m.score }} ({{ m.reasons.map(reasonLabel).join(', ') }})
      </div>
      <p class="mt-2">{{ t('registration.neverMerged') }}</p>
    </v-alert>
    <p v-if="previewFailed" class="mb-4">{{ t('registration.previewFailed') }}</p>

    <v-form @submit.prevent>
      <template v-if="step === 0">
        <v-select
          v-model="form.titleCode"
          :items="lists.title.options.value"
          :label="t('registration.field.titleCode')"
          clearable
        />
        <v-text-field v-model="form.firstName" :label="t('registration.field.firstName')" />
        <v-text-field v-model="form.lastName" :label="t('registration.field.lastName')" />
        <v-select
          v-model="form.sexCode"
          :items="lists.gender.options.value"
          :label="t('registration.field.sexCode')"
        />
        <v-text-field
          type="date"
          :max="today"
          :model-value="form.dateOfBirth"
          :label="t('registration.field.dateOfBirth')"
          @update:model-value="setDateOfBirth"
        />
        <v-text-field
          inputmode="numeric"
          :model-value="form.age"
          :label="t('registration.field.ageYears')"
          :hint="t('registration.ageHint')"
          @update:model-value="setAge"
        />
        <v-text-field v-model="form.nic" :label="t('registration.field.nic')" />
        <v-select
          v-model="form.referredByCode"
          :items="lists.referral.options.value"
          :label="t('registration.field.referredByCode')"
          clearable
        />
      </template>

      <template v-else-if="step === 1">
        <v-text-field
          v-model="form.mobile"
          inputmode="tel"
          :label="t('registration.field.mobile')"
        />
        <v-text-field
          v-model="form.otherPhone"
          inputmode="tel"
          :label="t('registration.field.otherPhone')"
        />
        <v-text-field v-model="form.email" type="email" :label="t('registration.field.email')" />
        <v-textarea
          v-model="form.address"
          rows="2"
          :label="t('registration.field.address')"
          :hint="t('registration.addressHint')"
        />
        <v-select
          v-model="form.cityCode"
          :items="lists.city.options.value"
          :label="t('registration.field.cityCode')"
          clearable
        />
        <v-select
          v-model="form.language"
          :items="options(LANGUAGES, 'language')"
          :label="t('registration.field.language')"
        />
      </template>

      <template v-else-if="step === 2">
        <v-text-field v-model="form.contactName" :label="t('registration.field.contactName')" />
        <v-select
          v-model="form.relationshipCode"
          :items="lists.relationship.options.value"
          :label="t('registration.field.relationshipCode')"
        />
        <v-text-field
          v-model="form.contactPhone"
          inputmode="tel"
          :label="t('registration.field.contactPhone')"
        />
        <v-select
          v-model="form.patientType"
          :items="options(PATIENT_TYPES, 'patientType')"
          :label="t('registration.field.patientType')"
        />
        <v-select
          v-model="form.allergyStatus"
          :items="options(ALLERGY_STATUSES, 'allergy')"
          :label="t('registration.field.allergyStatus')"
        />
        <template v-if="form.allergyStatus === 'RECORDED'">
          <v-card v-for="(a, i) in form.allergies" :key="i" class="pa-3 mb-3" variant="outlined">
            <v-text-field v-model="a.substance" :label="t('registration.field.substance')" />
            <v-select
              v-model="a.allergyTypeCode"
              :items="lists.allergyType.options.value"
              :label="t('registration.field.allergyTypeCode')"
              clearable
            />
            <v-select
              v-model="a.severityCode"
              :items="lists.severity.options.value"
              :label="t('registration.field.severityCode')"
              clearable
            />
            <v-text-field v-model="a.reaction" :label="t('registration.field.reaction')" />
            <v-btn
              v-if="form.allergies.length > 1"
              variant="text"
              @click="form.allergies.splice(i, 1)"
            >
              {{ t('registration.removeAllergy') }}
            </v-btn>
          </v-card>
          <v-btn variant="outlined" class="mb-4" @click="form.allergies.push(emptyAllergy())">
            {{ t('registration.addAllergy') }}
          </v-btn>
        </template>
      </template>

      <template v-else>
        <v-table density="compact" class="mb-4" data-test="review">
          <tbody>
            <tr v-for="([field, value], i) in review" :key="i">
              <th>{{ t(`registration.field.${field}`) }}</th>
              <td>{{ value }}</td>
            </tr>
          </tbody>
        </v-table>
        <p class="mb-2">{{ t('registration.privacyNotice') }}</p>
        <v-checkbox v-model="form.signed" :label="t('registration.field.signed')" />
        <v-select
          v-model="form.signedBy"
          :items="options(SIGNERS, 'signer')"
          :label="t('registration.field.signedBy')"
        />
        <v-text-field
          v-if="form.signedBy && form.signedBy !== 'PATIENT'"
          v-model="form.guardianName"
          :label="t('registration.field.guardianName')"
        />
      </template>
    </v-form>

    <div class="d-flex ga-2">
      <v-btn v-if="step > 0" :disabled="busy" data-test="back" @click="back">{{
        t('registration.back')
      }}</v-btn>
      <v-btn v-if="step < STEPS.length - 1" color="primary" data-test="next" @click="next">{{
        t('registration.next')
      }}</v-btn>
      <v-btn
        v-else
        color="primary"
        :loading="busy"
        :disabled="busy || cannotSave"
        data-test="save"
        @click="save"
        >{{ t('registration.save') }}</v-btn
      >
    </div>
  </template>
</template>
