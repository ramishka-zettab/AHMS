<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { isLocaleCode } from '../../core/i18n'
import { formatDateTime, formatNumber } from '../../core/i18n/formats'
import AllergyChips from '../patients/AllergyChips.vue'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { queueErrorKey } from './formatError'
import { createMyQueueApi, type MyQueueApi } from './myQueueApi'
import type { MyQueue } from './types'
import { usePolling } from './usePolling'

const props = defineProps<{ api?: MyQueueApi; referenceApi?: ReferenceDataApi }>()
const api = props.api ?? createMyQueueApi()
const { t, locale } = useI18n()
const auth = useAuthStore()
const gender = useReferenceList('gender', props.referenceApi ?? createReferenceDataApi())

const queue = ref<MyQueue | null>(null)
const loadError = ref<string | null>(null)
const actionError = ref<string | null>(null)
const busy = ref(false)
/** Counts every load; an answer for an older request is dropped. */
let loadSeq = 0

async function load() {
  const seq = ++loadSeq
  try {
    const result = await api.mine()
    if (seq !== loadSeq) return
    queue.value = result
    loadError.value = null
  } catch (e) {
    if (seq === loadSeq) loadError.value = t(queueErrorKey(e))
  }
}

async function callNext(event: MouseEvent) {
  // The second click of a double-click would carry the new token and so call a second patient.
  if (event.detail > 1 || busy.value) return
  busy.value = true
  actionError.value = null
  try {
    await api.callNext(queue.value?.current?.tokenId ?? null)
  } catch (e) {
    actionError.value = t(queueErrorKey(e))
  }
  // Also after a failure, since reception may have moved the queue.
  await load()
  busy.value = false
}

const SECTIONS = ['current', 'waiting', 'toArrive', 'seen'] as const
const sections = computed(() => {
  const q = queue.value
  if (!q) return []
  return SECTIONS.map((key) => ({
    key,
    rows: key === 'current' ? (q.current ? [q.current] : []) : q[key],
  }))
})

// The history API refuses a limited grant.
const readsHistory = computed(() => auth.hasFull('consultation.view'))

const code = computed(() => (isLocaleCode(locale.value) ? locale.value : 'en'))
const time = (value: string) => formatDateTime(value, code.value)
const sex = (value: string) => gender.options.value.find((o) => o.value === value)?.title ?? value

// A request counts as use of the session, so a locked screen asks for nothing and the server can end it.
usePolling(load, () => auth.locked)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('myQueue.title') }}</h1>
  <p v-if="queue?.room" class="mb-4">{{ t('myQueue.room', { room: queue.room }) }}</p>
  <v-alert v-if="actionError || loadError" type="error" class="mb-4" data-test="error">{{
    actionError ?? loadError
  }}</v-alert>
  <v-alert v-if="queue && queue.doctorId === null" type="info" data-test="no-profile">{{
    t('myQueue.noProfile')
  }}</v-alert>

  <template v-else-if="queue">
    <v-btn
      color="primary"
      class="mb-4"
      :disabled="busy || (!queue.current && !queue.waiting.length)"
      data-test="call-next"
      @click="callNext($event)"
      >{{ t('myQueue.callNext') }}</v-btn
    >
    <v-card v-for="section in sections" :key="section.key" class="mb-4" :data-test="section.key">
      <v-card-title>
        <h2 class="text-h6">{{ t(`myQueue.${section.key}`) }}</h2>
      </v-card-title>
      <v-card-text>
        <p v-if="!section.rows.length">{{ t('myQueue.none') }}</p>
        <v-table v-else density="compact">
          <thead>
            <tr>
              <th scope="col">{{ t('myQueue.column.token') }}</th>
              <th scope="col">{{ t('myQueue.column.patient') }}</th>
              <th scope="col">{{ t('myQueue.column.age') }}</th>
              <th scope="col">{{ t('myQueue.column.sex') }}</th>
              <th scope="col">{{ t(`myQueue.time.${section.key}`) }}</th>
              <th scope="col">{{ t('myQueue.column.type') }}</th>
              <th v-if="readsHistory" scope="col">
                {{ t('myQueue.column.history') }}
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in section.rows" :key="row.tokenId ?? `a${row.appointmentId}`">
              <td>
                <strong>{{ row.tokenNo }}</strong>
              </td>
              <!-- The allergies sit under the name, so a tablet shows them without scrolling sideways. -->
              <td class="py-1">
                <div>{{ row.patientName }} ({{ row.pid }})</div>
                <div
                  class="d-flex flex-wrap ga-1"
                  role="group"
                  :aria-label="t('myQueue.column.allergies')"
                >
                  <AllergyChips :status="row.allergyStatus" :allergies="row.allergies" />
                </div>
              </td>
              <td>{{ formatNumber(row.age, code) }}</td>
              <td>{{ sex(row.sexCode) }}</td>
              <td>{{ time(row.time) }}</td>
              <td>{{ t(`queue.visitType.${row.visitType}`) }}</td>
              <td v-if="readsHistory">
                <v-btn
                  size="small"
                  variant="text"
                  :to="{ name: 'patient-history', params: { id: row.patientId } }"
                  :aria-label="`${t('history.open')}: ${row.patientName}`"
                  :data-test="`history-${row.patientId}`"
                  >{{ t('history.open') }}</v-btn
                >
              </td>
            </tr>
          </tbody>
        </v-table>
      </v-card-text>
    </v-card>
  </template>
</template>
