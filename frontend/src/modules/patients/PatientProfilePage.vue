<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { PATIENT_TYPES, emptyAllergy, labelKeyOf } from '../registration/form'
import AllergyChips from './AllergyChips.vue'
import { createPatientsApi, type PatientDetails, type PatientsApi } from './api'
import PatientDocuments from './PatientDocuments.vue'

const props = defineProps<{ id: number; api?: PatientsApi; referenceApi?: ReferenceDataApi }>()
const api = props.api ?? createPatientsApi()
const refApi = props.referenceApi ?? createReferenceDataApi()
const { t, te } = useI18n()
const auth = useAuthStore()
const canChange = computed(() => auth.has('patient.create'))

const lists = {
  gender: useReferenceList('gender', refApi),
  city: useReferenceList('city', refApi),
  relationship: useReferenceList('relationship', refApi),
  allergyType: useReferenceList('allergy_type', refApi),
  severity: useReferenceList('allergy_severity', refApi),
}
const title = (list: keyof typeof lists, value: string | null) =>
  lists[list].options.value.find((i) => i.value === value)?.title ?? value

const patient = ref<PatientDetails | null>(null)
const error = ref<string | null>(null)
const problems = ref<{ field: string; messageKey: string }[]>([])
const busy = ref(false)
let loadSeq = 0

function message(e: unknown): string {
  if (!(e instanceof ApiRequestError)) return t('error.unknown')
  if (e.status === 403) return t('patients.noAccess')
  if (e.status === 404) return t('patients.notFound')
  if (e.status === 409) return t('patients.conflict')
  return t(e.apiError.messageKey)
}

async function load() {
  const seq = ++loadSeq
  try {
    const result = await api.get(props.id)
    if (seq === loadSeq) patient.value = result
  } catch (e) {
    if (seq !== loadSeq) return
    patient.value = null
    error.value = message(e)
  }
}

const edit = ref<ReturnType<typeof editable> | null>(null)
const allergy = ref<ReturnType<typeof emptyAllergy> | null>(null)

function editable(p: PatientDetails) {
  return {
    mobile: p.mobile ?? '',
    email: p.email ?? '',
    address: p.address ?? '',
    cityCode: p.cityCode,
    patientType: p.patientType,
    contactName: p.emergencyContact?.name ?? '',
    relationshipCode: p.emergencyContact?.relationshipCode ?? null,
    contactPhone: p.emergencyContact?.phone ?? '',
  }
}

/** Runs one change and takes the record it returns. On a conflict the record is read again. */
async function change(action: () => Promise<PatientDetails>) {
  if (busy.value) return
  busy.value = true
  error.value = null
  problems.value = []
  try {
    patient.value = await action()
    edit.value = null
    allergy.value = null
  } catch (e) {
    if (e instanceof ApiRequestError && e.apiError.fieldErrors.length) {
      problems.value = e.apiError.fieldErrors
    } else {
      error.value = message(e)
      if (e instanceof ApiRequestError && e.status === 409) {
        edit.value = null
        await load()
      }
    }
  } finally {
    busy.value = false
  }
}

function save() {
  const form = edit.value!
  const contact = {
    name: form.contactName.trim(),
    relationshipCode: form.relationshipCode ?? '',
    phone: form.contactPhone.trim(),
  }
  void change(() =>
    api.update(props.id, {
      version: patient.value!.version,
      mobile: form.mobile.trim(),
      email: form.email.trim() || null,
      address: form.address.trim() || null,
      cityCode: form.cityCode,
      patientType: form.patientType,
      emergencyContact: contact.name || contact.phone || contact.relationshipCode ? contact : null,
    }),
  )
}

function saveAllergy() {
  const a = allergy.value!
  void change(() =>
    api.recordAllergy(props.id, {
      ...a,
      substance: a.substance.trim(),
      reaction: a.reaction.trim() || null,
    }),
  )
}

const noKnown = () => change(() => api.noKnownAllergies(props.id))

const fieldLabel = (field: string) => t(`registration.field.${labelKeyOf(field)}`)
const problemText = (p: { field: string; messageKey: string }) =>
  `${fieldLabel(p.field)}: ${t(te(p.messageKey) ? p.messageKey : 'validation.invalid')}`

const fullName = computed(() =>
  [patient.value?.firstName, patient.value?.lastName].filter(Boolean).join(' '),
)

const overview = computed(() => {
  const p = patient.value!
  const contact = p.emergencyContact
  const rows: [string, string | null][] = [
    ['dateOfBirth', p.dateOfBirth],
    ['nic', p.nic],
    ['mobile', p.mobile],
    ['email', p.email],
    ['address', p.address],
    ['cityCode', title('city', p.cityCode)],
    ['language', t(`registration.language.${p.language}`)],
    ['contactName', contact?.name ?? null],
    ['relationshipCode', title('relationship', contact?.relationshipCode ?? null)],
    ['contactPhone', contact?.phone ?? null],
  ]
  return rows.filter(([, value]) => value)
})

watch(
  () => props.id,
  () => {
    patient.value = null
    edit.value = null
    allergy.value = null
    error.value = null
    problems.value = []
    void load()
  },
  { immediate: true },
)
</script>

<template>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>
  <v-alert v-if="problems.length" type="error" class="mb-4" data-test="problems">
    <div v-for="p in problems" :key="p.field">{{ problemText(p) }}</div>
  </v-alert>

  <template v-if="patient">
    <v-card class="pa-4 mb-4" data-test="banner">
      <h1 class="text-h5">{{ fullName }}</h1>
      <p>
        {{ patient.pid }} · {{ title('gender', patient.sexCode) }} ·
        {{ t('registration.field.ageYears') }}: {{ patient.age }} ·
        {{ t(`registration.patientType.${patient.patientType}`) }}
      </p>
      <div class="d-flex flex-wrap ga-2 mt-2">
        <AllergyChips :status="patient.allergyStatus" :allergies="patient.allergies" />
        <v-chip
          class="h-auto text-wrap py-1"
          :color="patient.privacyNoticeSigned ? 'success' : 'warning'"
          >{{
            patient.privacyNoticeSigned ? t('patients.privacySigned') : t('patients.privacyMissing')
          }}</v-chip
        >
      </div>
      <v-btn
        v-if="auth.hasFull('consultation.view') && auth.hasFull('patient.view')"
        class="mt-3"
        variant="outlined"
        :to="{ name: 'patient-history', params: { id: patient.id } }"
        data-test="history"
        >{{ t('history.open') }}</v-btn
      >
      <div v-if="canChange" class="d-flex flex-wrap ga-2 mt-3">
        <v-btn data-test="edit" @click="edit = editable(patient)">{{ t('patients.edit') }}</v-btn>
        <v-btn
          v-if="patient.allergyStatus === 'NOT_RECORDED'"
          :disabled="busy"
          data-test="none-known"
          @click="noKnown"
          >{{ t('patients.markNoAllergies') }}</v-btn
        >
        <v-btn data-test="add-allergy" @click="allergy = emptyAllergy()">{{
          t('patients.recordAllergy')
        }}</v-btn>
      </div>
    </v-card>

    <v-form v-if="allergy" class="mb-4" @submit.prevent>
      <v-text-field v-model="allergy.substance" :label="t('registration.field.substance')" />
      <v-select
        v-model="allergy.allergyTypeCode"
        :items="lists.allergyType.options.value"
        :label="t('registration.field.allergyTypeCode')"
        clearable
      />
      <v-select
        v-model="allergy.severityCode"
        :items="lists.severity.options.value"
        :label="t('registration.field.severityCode')"
        clearable
      />
      <v-text-field v-model="allergy.reaction" :label="t('registration.field.reaction')" />
      <v-btn color="primary" :disabled="busy" data-test="save-allergy" @click="saveAllergy">{{
        t('patients.save')
      }}</v-btn>
      <v-btn variant="text" @click="allergy = null">{{ t('patients.cancel') }}</v-btn>
    </v-form>

    <v-form v-if="edit" class="mb-4" @submit.prevent>
      <v-text-field v-model="edit.mobile" :label="t('registration.field.mobile')" />
      <v-text-field v-model="edit.email" :label="t('registration.field.email')" />
      <v-textarea v-model="edit.address" rows="2" :label="t('registration.field.address')" />
      <v-select
        v-model="edit.cityCode"
        :items="lists.city.options.value"
        :label="t('registration.field.cityCode')"
        clearable
      />
      <v-select
        v-model="edit.patientType"
        :items="PATIENT_TYPES.map((v) => ({ value: v, title: t(`registration.patientType.${v}`) }))"
        :label="t('registration.field.patientType')"
      />
      <v-text-field v-model="edit.contactName" :label="t('registration.field.contactName')" />
      <v-select
        v-model="edit.relationshipCode"
        :items="lists.relationship.options.value"
        :label="t('registration.field.relationshipCode')"
      />
      <v-text-field v-model="edit.contactPhone" :label="t('registration.field.contactPhone')" />
      <v-btn color="primary" :disabled="busy" data-test="save" @click="save">{{
        t('patients.save')
      }}</v-btn>
      <v-btn variant="text" @click="edit = null">{{ t('patients.cancel') }}</v-btn>
    </v-form>

    <h2 class="text-h6 mb-2">{{ t('patients.overview') }}</h2>
    <v-table density="compact">
      <tbody>
        <tr v-for="[field, value] in overview" :key="field">
          <th>{{ t(`registration.field.${field}`) }}</th>
          <td>{{ value }}</td>
        </tr>
      </tbody>
    </v-table>

    <PatientDocuments
      v-if="auth.has('patient.document.view')"
      :key="patient.id"
      :patient-id="patient.id"
      :api="api"
    />
  </template>
</template>
