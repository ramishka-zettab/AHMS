<script setup lang="ts">
/** The privacy notice as the signer reads it, who signs, and the separate consents (AHMS-68). */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { getRecord } from '../../core/offline/localStore'
import type { ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import type { PrivacyNotice } from './api'
import { SIGNERS } from './form'

const props = defineProps<{
  /** Asks the server for the notice in force. */
  load: () => Promise<PrivacyNotice>
  /** Show the notice kept on this computer instead of asking. */
  offline?: boolean
  /** The patient's preferred language, as the form holds it. */
  language?: string | null
  referenceApi?: ReferenceDataApi
  /** The message under each field, by server field name. */
  errors?: Record<string, string>
}>()

const signed = defineModel<boolean>('signed', { default: false })
const signedBy = defineModel<string | null>('signedBy', { default: null })
const guardianName = defineModel<string>('guardianName', { default: '' })
const guardianRelationshipCode = defineModel<string | null>('guardianRelationshipCode', {
  default: null,
})
const noticeVersion = defineModel<number | null>('noticeVersion', { default: null })
const photoConsent = defineModel<boolean>('photoConsent', { default: false })
const researchConsent = defineModel<boolean>('researchConsent', { default: false })

const { t, locale } = useI18n()
const relationships = useReferenceList('relationship', props.referenceApi)
const notice = ref<PrivacyNotice | null>(null)
const loaded = ref(false)

const textLanguage = computed(
  () => (props.language?.toLowerCase() ?? locale.value) as keyof PrivacyNotice['text'],
)
const signers = computed(() =>
  SIGNERS.map((value) => ({ value, title: t(`registration.signer.${value}`) })),
)
const error = (field: string) => (props.errors?.[field] ? t(props.errors[field]) : '')

async function storedNotice(): Promise<PrivacyNotice | null> {
  try {
    const rules = await getRecord<{ notice?: PrivacyNotice } | null>(
      'snapshot',
      'registrationRules',
    )
    return rules?.notice ?? null
  } catch {
    return null
  }
}

/** Counts loads; an answer to an older one is dropped. */
let loadSeq = 0

async function show() {
  const seq = ++loadSeq
  const found = props.offline ? await storedNotice() : await props.load().catch(storedNotice)
  if (seq !== loadSeq) return
  notice.value = found
  loaded.value = true
  // A tick given to another wording does not carry over to this one.
  if (noticeVersion.value !== null && noticeVersion.value !== (found?.version ?? null)) {
    signed.value = false
  }
  // The version recorded is the one on screen.
  noticeVersion.value = found?.version ?? null
}

onMounted(show)
watch(() => props.offline, show)
</script>

<template>
  <p class="mb-2">{{ t('registration.privacyNotice') }}</p>
  <template v-if="notice">
    <v-alert v-if="!notice.approved" type="info" variant="tonal" class="mb-2">{{
      t('registration.noticeDraft')
    }}</v-alert>
    <v-card variant="outlined" class="pa-3 mb-2">
      <p :lang="textLanguage" data-test="notice">{{ notice.text[textLanguage] }}</p>
    </v-card>
  </template>
  <v-alert v-else-if="loaded" type="warning" variant="tonal" class="mb-2">{{
    t('registration.noticeUnavailable')
  }}</v-alert>
  <v-checkbox
    v-model="signed"
    data-test="signed"
    :label="t('registration.field.signed')"
    :error-messages="error('privacyNotice.signed')"
  />
  <v-select
    v-model="signedBy"
    :items="signers"
    :label="t('registration.field.signedBy')"
    :error-messages="error('privacyNotice.signedBy')"
  />
  <template v-if="signedBy && signedBy !== 'PATIENT'">
    <v-text-field
      v-model="guardianName"
      data-test="guardianName"
      :label="t('registration.field.guardianName')"
      :error-messages="error('privacyNotice.guardianName')"
    />
    <v-select
      v-model="guardianRelationshipCode"
      :items="relationships.options.value"
      :label="t('registration.field.guardianRelationshipCode')"
      :error-messages="error('privacyNotice.guardianRelationshipCode')"
    />
  </template>
  <v-checkbox
    v-model="photoConsent"
    data-test="photoConsent"
    :label="t('registration.field.photoConsent')"
    hide-details
  />
  <v-checkbox
    v-model="researchConsent"
    data-test="researchConsent"
    :label="t('registration.field.researchConsent')"
    hide-details
    class="mb-3"
  />
</template>
