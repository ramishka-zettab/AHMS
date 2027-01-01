<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import type { PrescriptionsApi } from './api'

/** The photo of the paper. Saving a prescription never waits for it; it is added here, with a connection. */
const props = defineProps<{
  api: PrescriptionsApi
  id: number
  hasPhoto: boolean
  offline: boolean
}>()
const emit = defineEmits<{ added: [id: number] }>()
/** What the server accepts: a camera's or a scanner's file. */
const ACCEPT = '.jpg,.jpeg,.png,.pdf'

const { t, te } = useI18n()
const auth = useAuthStore()
const busy = ref(false)
const error = ref<string | null>(null)
const justAdded = ref(false)
const picker = ref<HTMLInputElement | null>(null)
const kept = computed(() => props.hasPhoto || justAdded.value)

function message(e: unknown): string {
  const issue = fieldErrorKeys(e, te).file
  if (issue) return t(issue)
  if (e instanceof ApiRequestError && e.status === 413) return t('validation.DocumentTooLarge')
  if (e instanceof ApiRequestError && e.status === 503) return t('patients.documents.unavailable')
  return t(errorKey(e))
}

async function add(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  // Cleared, so that choosing the same file again is noticed.
  input.value = ''
  if (!file || busy.value) return
  busy.value = true
  error.value = null
  try {
    await props.api.addPhoto(props.id, file)
    justAdded.value = true
    emit('added', props.id)
  } catch (e) {
    error.value = message(e)
  }
  busy.value = false
}

async function view() {
  if (busy.value) return
  busy.value = true
  error.value = null
  try {
    const { url } = await props.api.photoLink(props.id)
    // Sent as an attachment, so the browser saves it and stays on this page.
    const link = document.createElement('a')
    link.href = url
    link.rel = 'noreferrer'
    document.body.appendChild(link)
    link.click()
    link.remove()
  } catch (e) {
    error.value = message(e)
  }
  busy.value = false
}
</script>

<template>
  <div>
    <v-alert v-if="error" type="error" density="compact" class="mb-2">{{ error }}</v-alert>
    <div class="d-flex flex-wrap align-center ga-2">
      <span v-if="justAdded">{{ t('prescriptions.photoAdded') }}</span>
      <span v-else-if="!kept" class="text-warning">{{ t('prescriptions.noPhoto') }}</span>
      <v-btn
        v-if="kept && auth.has('pharmacy.dispense')"
        variant="text"
        size="small"
        data-test="view-photo"
        :disabled="busy || offline"
        @click="view"
        >{{ t('prescriptions.viewPhoto') }}</v-btn
      >
      <template v-if="auth.has('prescription.enter')">
        <input
          ref="picker"
          type="file"
          class="d-none"
          :accept="ACCEPT"
          :aria-label="t('prescriptions.addPhoto')"
          @change="add"
        />
        <v-btn
          variant="outlined"
          size="small"
          :loading="busy"
          :disabled="busy || offline"
          @click="picker?.click()"
          >{{ t(kept ? 'prescriptions.newPhoto' : 'prescriptions.addPhoto') }}</v-btn
        >
      </template>
    </div>
  </div>
</template>
