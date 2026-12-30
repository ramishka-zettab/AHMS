<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, unanswered } from '../../core/http/apiError'
import { device } from '../../core/offline/device'
import { useOfflineAction } from '../../core/offline/useOfflineAction'
import type { ReferenceDataApi } from '../reference-data/api'
import PrivacyConsent from '../registration/PrivacyConsent.vue'
import { useReferenceList } from '../reference-data/useReferenceList'
import { LANGUAGES, PATIENT_TYPES } from '../registration/form'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import type { QuickRegisterApi, QuickRegisterRequest } from './api'
import { checkQuickRegistration, nextPatientTempNumber } from './offlineRegistration'
import type { LocalPatient } from './offlineWalkIn'

const props = defineProps<{
  api: QuickRegisterApi
  referenceApi?: ReferenceDataApi
  disabled: boolean
  /** Save on this computer instead of asking the server. */
  offline?: boolean
}>()
const emit = defineEmits<{
  registered: [patient: LocalPatient]
  cancel: []
}>()
const { t, te } = useI18n()
const auth = useAuthStore()
const sexes = useReferenceList('gender', props.referenceApi)
const outbox = useOfflineAction<unknown>({
  mode: 'OFFLINE_OK',
  entity: 'patient',
  type: 'patient.register',
})

const form = reactive({
  firstName: '',
  lastName: '',
  sexCode: null as string | null,
  age: '',
  mobile: '',
  language: null as string | null,
  patientType: null as string | null,
  signed: false,
  signedBy: null as string | null,
  guardianName: '',
  guardianRelationshipCode: null as string | null,
  noticeVersion: null as number | null,
  photoConsent: false,
  researchConsent: false,
})
const busy = ref(false)
const error = ref<string | null>(null)
const fields = ref<Record<string, string>>({})

const languages = computed(() =>
  LANGUAGES.map((value) => ({ value, title: t(`registration.language.${value}`) })),
)
const types = computed(() =>
  PATIENT_TYPES.map((value) => ({ value, title: t(`registration.patientType.${value}`) })),
)
const fieldError = (field: string) => (fields.value[field] ? t(fields.value[field]) : '')

/** Saves to the outbox under a temporary number; nothing is saved when the server would refuse it. */
async function queueForUpload(
  request: QuickRegisterRequest,
  author: string | undefined,
): Promise<string | null> {
  if (!device.value || !outbox.allowed.value) return null
  const problems = await checkQuickRegistration(request)
  if (Object.keys(problems).length) {
    fields.value = problems
    return null
  }
  const tempNumber = await nextPatientTempNumber(device.value.shortName)
  // Another user may have signed in while this waited; their store must not take this patient.
  if (auth.user?.id !== author) return null
  const done = await outbox.run({ tempNumber, quick: true, registration: request })
  return done ? tempNumber : null
}

/** Null when the registration was not saved. Without an answer from the server it is saved here. */
async function register(request: QuickRegisterRequest) {
  const author = auth.user?.id
  if (!props.offline) {
    try {
      return await props.api.registerQuick(request)
    } catch (e) {
      if (!unanswered(e) || auth.user?.id !== author || !outbox.allowed.value) throw e
    }
  }
  const tempNumber = await queueForUpload(request, author)
  return tempNumber === null ? null : { id: undefined, pid: tempNumber }
}

async function save() {
  if (busy.value || props.disabled) return
  busy.value = true
  error.value = null
  fields.value = {}
  const lastName = form.lastName.trim() || null
  try {
    const saved = await register({
      firstName: form.firstName.trim(),
      lastName,
      sexCode: form.sexCode,
      ageYears: /^\d+$/.test(form.age.trim()) ? Number(form.age) : null,
      mobile: form.mobile.trim(),
      language: form.language,
      patientType: form.patientType,
      privacyNotice: {
        signed: form.signed,
        signedBy: form.signedBy,
        // The box is hidden when the patient signs; what was typed in it must not be stored.
        guardianName: form.signedBy === 'PATIENT' ? null : form.guardianName.trim() || null,
        guardianRelationshipCode:
          form.signedBy === 'PATIENT' ? null : form.guardianRelationshipCode,
        noticeVersion: form.noticeVersion,
        photoConsent: form.photoConsent,
        researchConsent: form.researchConsent,
      },
    })
    if (saved) {
      emit('registered', {
        id: saved.id,
        pid: saved.pid,
        name: [form.firstName.trim(), lastName].filter(Boolean).join(' '),
        patientType: form.patientType!,
      })
    }
  } catch (e) {
    fields.value = fieldErrorKeys(e, te)
    // The server names the age either way; the screen has only the age box.
    if (fields.value.dateOfBirth) fields.value.ageYears = fields.value.dateOfBirth
    error.value = t(
      e instanceof ApiRequestError && e.status === 409 ? 'walkIn.registerFailed' : errorKey(e),
    )
  }
  busy.value = false
}
</script>

<template>
  <form data-test="quick-form" @submit.prevent="save">
    <v-alert v-if="error" type="error" class="mb-3" data-test="quick-error">{{ error }}</v-alert>
    <v-row dense>
      <v-col cols="12" sm="6">
        <v-text-field
          v-model="form.firstName"
          data-test="firstName"
          :label="t('registration.field.firstName')"
          :error-messages="fieldError('firstName')"
        />
      </v-col>
      <v-col cols="12" sm="6">
        <v-text-field
          v-model="form.lastName"
          data-test="lastName"
          :label="t('registration.field.lastName')"
          :error-messages="fieldError('lastName')"
        />
      </v-col>
      <v-col cols="12" sm="4">
        <v-select
          v-model="form.sexCode"
          :items="sexes.options.value"
          :label="t('registration.field.sexCode')"
          :error-messages="fieldError('sexCode')"
        />
      </v-col>
      <v-col cols="12" sm="4">
        <v-text-field
          v-model="form.age"
          data-test="age"
          inputmode="numeric"
          :label="t('registration.field.ageYears')"
          :error-messages="fieldError('ageYears')"
        />
      </v-col>
      <v-col cols="12" sm="4">
        <v-text-field
          v-model="form.mobile"
          data-test="mobile"
          inputmode="tel"
          :label="t('registration.field.mobile')"
          :error-messages="fieldError('mobile')"
        />
      </v-col>
      <v-col cols="12" sm="6">
        <v-select
          v-model="form.language"
          :items="languages"
          :label="t('registration.field.language')"
          :error-messages="fieldError('language')"
        />
      </v-col>
      <v-col cols="12" sm="6">
        <v-select
          v-model="form.patientType"
          :items="types"
          :label="t('registration.field.patientType')"
          :error-messages="fieldError('patientType')"
        />
      </v-col>
    </v-row>
    <PrivacyConsent
      v-model:signed="form.signed"
      v-model:signed-by="form.signedBy"
      v-model:guardian-name="form.guardianName"
      v-model:guardian-relationship-code="form.guardianRelationshipCode"
      v-model:notice-version="form.noticeVersion"
      v-model:photo-consent="form.photoConsent"
      v-model:research-consent="form.researchConsent"
      :load="api.privacyNotice"
      :offline="offline"
      :language="form.language"
      :reference-api="referenceApi"
      :errors="fields"
    />
    <div class="d-flex flex-wrap ga-2">
      <v-btn type="submit" color="primary" data-test="quick-save" :disabled="busy || disabled">{{
        t('registration.save')
      }}</v-btn>
      <v-btn variant="text" @click="$emit('cancel')">{{ t('walkIn.cancel') }}</v-btn>
    </div>
  </form>
</template>
