<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, NETWORK_ERROR } from '../../core/http/apiError'
import type { LocaleCode } from '../../core/i18n'
import { formatDateTime, formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { errorKey } from '../settings/formatError'
import type { PatientDocument, PatientDocumentList, PatientsApi } from './api'

/** A patient's files (AHMS-63). Nothing is deleted or replaced: each upload is a new document. */
const props = defineProps<{ patientId: number; api: PatientsApi }>()
const ACCEPT = '.pdf,.jpg,.jpeg,.png'
const KB = 1024
const MB = KB * KB

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const online = useOnline()
const canUpload = computed(() => auth.has('patient.document.upload'))

const data = ref<PatientDocumentList | null>(null)
const page = ref(1)
const error = ref<string | null>(null)
const busy = ref(false)
const picker = ref<HTMLInputElement | null>(null)
let loadSeq = 0

const items = computed(() => data.value?.documents.items ?? [])
const pages = computed(() => data.value?.documents.totalPages ?? 0)
const date = (d: PatientDocument) => formatDateTime(d.uploadedAt, locale.value as LocaleCode)

function size(bytes: number) {
  const [value, unit] = bytes < MB ? [bytes / KB, 'KB'] : [bytes / MB, 'MB']
  return `${formatNumber(Math.max(1, Math.round(value * 10) / 10), locale.value as LocaleCode)} ${unit}`
}

function message(e: unknown): string {
  if (!(e instanceof ApiRequestError)) return t('error.unknown')
  const issue = e.apiError.fieldErrors[0]
  if (issue) return t(te(issue.messageKey) ? issue.messageKey : 'validation.invalid')
  if (e.status === 403) return t('patients.noAccess')
  if (e.status === 404) return t('patients.notFound')
  if (e.status === 413) return t('validation.DocumentTooLarge')
  if (e.status === 503) return t('patients.documents.unavailable')
  return t(errorKey(e))
}

async function load() {
  const seq = ++loadSeq
  try {
    const result = await props.api.documents(props.patientId, page.value - 1)
    if (seq === loadSeq) data.value = result
  } catch (e) {
    if (seq === loadSeq) error.value = message(e)
  }
}

async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  // Cleared, so that choosing the same file again is noticed.
  input.value = ''
  if (!file || !data.value || busy.value) return
  error.value = null
  if (file.size === 0) {
    error.value = t('patients.documents.emptyFile')
    return
  }
  if (file.size > data.value.maxSizeMb * MB) {
    error.value = t('validation.DocumentTooLarge')
    return
  }
  busy.value = true
  try {
    await props.api.uploadDocument(props.patientId, file)
    page.value = 1
    await load()
  } catch (e) {
    error.value = message(e)
    // The answer may have been lost after the file was saved: show what is there before a second try.
    if (e instanceof ApiRequestError && e.apiError.code === NETWORK_ERROR.code) await load()
  } finally {
    busy.value = false
  }
}

async function download(document_: PatientDocument) {
  if (busy.value) return
  busy.value = true
  error.value = null
  try {
    const { url } = await props.api.documentLink(props.patientId, document_.id)
    // The file is sent as an attachment, so the browser saves it and stays on this page. No new tab: browsers block
    // one opened after waiting for the server.
    const link = document.createElement('a')
    link.href = url
    link.rel = 'noreferrer'
    document.body.appendChild(link)
    link.click()
    link.remove()
  } catch (e) {
    error.value = message(e)
  } finally {
    busy.value = false
  }
}

function turn(to: number) {
  page.value = to
  error.value = null
  void load()
}

onMounted(load)
</script>

<template>
  <v-card class="pa-4 mt-4" data-test="documents">
    <h2 class="text-h6">{{ t('patients.documents.title') }}</h2>
    <p class="text-body-2 text-medium-emphasis mb-2">{{ t('patients.documents.subtitle') }}</p>
    <v-alert v-if="!online" type="warning" class="mb-3">{{
      t('patients.documents.offline')
    }}</v-alert>
    <v-alert v-if="error" type="error" class="mb-3" data-test="documents-error">{{
      error
    }}</v-alert>

    <p v-if="data && !items.length">{{ t('patients.documents.empty') }}</p>
    <v-table v-else-if="data" density="compact" class="documents-table">
      <thead>
        <tr>
          <th scope="col">{{ t('patients.documents.document') }}</th>
          <th scope="col">{{ t('patients.documents.added') }}</th>
          <th scope="col">{{ t('patients.documents.by') }}</th>
          <th scope="col">{{ t('patients.documents.size') }}</th>
          <th scope="col">
            <span class="d-sr-only">{{ t('patients.documents.download') }}</span>
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="d in items" :key="d.id">
          <td class="text-break">{{ d.name }}</td>
          <td>{{ date(d) }}</td>
          <td>{{ d.uploadedBy }}</td>
          <td>{{ size(d.sizeBytes) }}</td>
          <td>
            <v-btn
              variant="text"
              :disabled="busy || !online"
              :aria-label="t('patients.documents.downloadName', { name: d.name })"
              :data-test="`download-${d.id}`"
              @click="download(d)"
              >{{ t('patients.documents.download') }}</v-btn
            >
          </td>
        </tr>
      </tbody>
    </v-table>
    <v-pagination v-if="pages > 1" :model-value="page" :length="pages" @update:model-value="turn" />

    <div v-if="canUpload && data" class="d-flex flex-wrap align-center ga-3 mt-3">
      <input
        ref="picker"
        type="file"
        class="d-none"
        :accept="ACCEPT"
        :aria-label="t('patients.documents.upload')"
        @change="upload"
      />
      <v-btn
        color="primary"
        :loading="busy"
        :disabled="busy || !online"
        data-test="upload"
        @click="picker?.click()"
        >{{ t('patients.documents.upload') }}</v-btn
      >
      <span class="text-body-2">{{ t('patients.documents.hint', { max: data.maxSizeMb }) }}</span>
    </div>
  </v-card>
</template>

<style scoped>
/* Five columns have to fit a tablet held upright, in Tamil too. */
.documents-table :deep(th),
.documents-table :deep(td) {
  padding-inline: 6px !important;
}
</style>
