<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError } from '../../core/http/apiError'
import type { ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { LANGUAGES, PATIENT_TYPES, SIGNERS } from '../registration/form'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import type { QuickRegisterApi } from './api'

const props = defineProps<{
  api: QuickRegisterApi
  referenceApi?: ReferenceDataApi
  disabled: boolean
}>()
const emit = defineEmits<{
  registered: [patient: { id: number; pid: string; name: string; patientType: string }]
  cancel: []
}>()
const { t, te } = useI18n()
const sexes = useReferenceList('gender', props.referenceApi)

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
const signers = computed(() =>
  SIGNERS.map((value) => ({ value, title: t(`registration.signer.${value}`) })),
)
const fieldError = (field: string) => (fields.value[field] ? t(fields.value[field]) : '')

async function save() {
  if (busy.value || props.disabled) return
  busy.value = true
  error.value = null
  fields.value = {}
  const lastName = form.lastName.trim() || null
  try {
    const saved = await props.api.registerQuick({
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
      },
    })
    emit('registered', {
      id: saved.id,
      pid: saved.pid,
      name: [form.firstName.trim(), lastName].filter(Boolean).join(' '),
      patientType: form.patientType!,
    })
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
    <p class="mb-1">{{ t('registration.privacyNotice') }}</p>
    <v-checkbox
      v-model="form.signed"
      data-test="signed"
      :label="t('registration.field.signed')"
      :error-messages="fieldError('privacyNotice.signed')"
    />
    <v-select
      v-model="form.signedBy"
      :items="signers"
      :label="t('registration.field.signedBy')"
      :error-messages="fieldError('privacyNotice.signedBy')"
    />
    <v-text-field
      v-if="form.signedBy && form.signedBy !== 'PATIENT'"
      v-model="form.guardianName"
      data-test="guardianName"
      :label="t('registration.field.guardianName')"
      :error-messages="fieldError('privacyNotice.guardianName')"
    />
    <div class="d-flex flex-wrap ga-2">
      <v-btn type="submit" color="primary" data-test="quick-save" :disabled="busy || disabled">{{
        t('registration.save')
      }}</v-btn>
      <v-btn variant="text" @click="$emit('cancel')">{{ t('walkIn.cancel') }}</v-btn>
    </div>
  </form>
</template>
