<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { formatDateTime } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import { errorKey } from '../settings/formatError'
import PageButtons from '../stock/PageButtons.vue'
import type { PrescriptionsApi, QueuedPrescription, QueuePage } from './api'
import PrescriptionPhoto from './PrescriptionPhoto.vue'

/** What waits to be dispensed, and the one change a saved prescription allows: "entered in error". */
const props = defineProps<{
  api: PrescriptionsApi
  offline: boolean
  /** Goes up when the list should be read again. */
  version: number
}>()
const emit = defineEmits<{ photo: [id: number] }>()
const { t, locale } = useI18n()
const auth = useAuthStore()

/** The same limit as the server's request. */
const REASON_MAX = 500

const list = ref<QueuePage | null>(null)
/** Why "entered in error" failed; it stays while the list is read again. */
const error = ref<string | null>(null)
/** Why the list could not be read; gone as soon as it can. */
const loadError = ref<string | null>(null)
const marking = ref<QueuedPrescription | null>(null)
const reason = ref('')
const busy = ref(false)

const canMark = computed(() => auth.has('prescription.verify'))
const dateTime = (value: string) => formatDateTime(value, locale.value as LocaleCode)

/** Counts loads; an answer to an older one is dropped. */
let loadSeq = 0
async function load(page = list.value?.page ?? 0) {
  if (props.offline) return
  const seq = ++loadSeq
  try {
    const found = await props.api.queue(page)
    if (seq !== loadSeq) return
    // The last row of the last page is gone: show the last page there still is.
    if (!found.items.length && page > 0) {
      await load(Math.max(0, Math.min(page, found.totalPages) - 1))
      return
    }
    list.value = found
    loadError.value = null
  } catch (e) {
    if (seq === loadSeq) loadError.value = t(errorKey(e))
  }
}

function photoAdded(id: number) {
  emit('photo', id)
  void load()
}

function mark(row: QueuedPrescription | null) {
  marking.value = row
  reason.value = ''
  error.value = null
}

async function confirm() {
  if (busy.value || props.offline || !marking.value || !reason.value.trim()) return
  busy.value = true
  error.value = null
  try {
    await props.api.enteredInError(marking.value.id, reason.value.trim())
    marking.value = null
    await load()
  } catch (e) {
    const gone = e instanceof ApiRequestError && (e.status === 404 || e.status === 409)
    error.value = t(gone ? 'prescriptions.notWaiting' : errorKey(e))
    if (gone) {
      marking.value = null
      await load()
    }
  }
  busy.value = false
}

watch(
  () => [props.version, props.offline],
  () => void load(),
)
onMounted(() => void load())
</script>

<template>
  <v-card class="pa-4 mt-6" data-test="ready">
    <h2 class="text-h6 mb-2">{{ t('prescriptions.ready') }}</h2>
    <v-alert v-if="loadError && !offline" type="error" class="mb-3">
      <div class="d-flex flex-wrap align-center ga-3">
        <span>{{ loadError }}</span>
        <v-btn variant="outlined" size="small" data-test="ready-retry" @click="load()">{{
          t('registration.retry')
        }}</v-btn>
      </div>
    </v-alert>
    <v-alert v-if="error" type="error" class="mb-3">{{ error }}</v-alert>
    <p v-if="offline">{{ t('prescriptions.readyOffline') }}</p>
    <p v-else-if="list && list.items.length === 0">{{ t('prescriptions.readyEmpty') }}</p>
    <template v-else-if="list">
      <v-table density="compact">
        <!-- Three columns, so that the action stays in sight at tablet width in every language. -->
        <thead>
          <tr>
            <th scope="col">{{ t('prescriptions.number') }}</th>
            <th scope="col">{{ t('prescriptions.patient') }}</th>
            <th v-if="canMark" scope="col">{{ t('prescriptions.action') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in list.items" :key="row.id">
            <td class="py-2">
              <strong>{{ row.rxNo }}</strong>
              <div v-if="row.tempNo">{{ row.tempNo }}</div>
              <div v-if="row.paperNo">
                {{ t('prescriptions.paper', { number: row.paperNo }) }}
              </div>
            </td>
            <td class="py-2">
              <div>{{ row.patientName }} ({{ row.pid }})</div>
              <div>{{ row.doctorName }}</div>
              <div>{{ t('prescriptions.checkedAt') }}: {{ dateTime(row.eventAt) }}</div>
              <PrescriptionPhoto
                :id="row.id"
                :api="api"
                :has-photo="row.hasPhoto"
                :offline="offline"
                :data-test="`photo-${row.id}`"
                @added="photoAdded"
              />
            </td>
            <td v-if="canMark">
              <v-btn variant="text" size="small" :data-test="`mark-${row.id}`" @click="mark(row)">{{
                t('prescriptions.markError')
              }}</v-btn>
            </td>
          </tr>
        </tbody>
      </v-table>
      <PageButtons :page="list.page" :total-pages="list.totalPages" name="ready" @go="load" />
    </template>

    <form v-if="marking" class="mt-4" data-test="error-form" @submit.prevent="confirm">
      <p class="mb-2">{{ marking.rxNo }} · {{ marking.patientName }} ({{ marking.pid }})</p>
      <v-textarea
        v-model="reason"
        rows="2"
        :maxlength="REASON_MAX"
        :label="t('prescriptions.errorReason')"
        data-test="reason"
      />
      <div class="d-flex flex-wrap ga-2">
        <v-btn
          type="submit"
          color="error"
          data-test="confirm-error"
          :disabled="busy || offline || !reason.trim()"
          >{{ t('prescriptions.confirmError') }}</v-btn
        >
        <v-btn variant="text" @click="mark(null)">{{ t('prescriptions.cancel') }}</v-btn>
      </div>
    </form>
  </v-card>
</template>
