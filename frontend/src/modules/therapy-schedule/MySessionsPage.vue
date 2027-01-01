<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { unanswered } from '../../core/http/apiError'
import type { LocaleCode } from '../../core/i18n'
import { formatNumber } from '../../core/i18n/formats'
import { pulledPages } from '../../core/offline/pull'
import { useOfflineAction } from '../../core/offline/useOfflineAction'
import { useOnline } from '../../core/useOnline'
import AllergyChips from '../patients/AllergyChips.vue'
import { hospitalToday } from '../price-list/priceFields'
import type { ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey } from '../settings/formatError'
import RefusedChanges from '../sync/RefusedChanges.vue'
import { shortTime } from '../treatment-plans/planForm'
import { createTherapyScheduleApi, type SessionEnd, type TherapyScheduleApi } from './api'
import {
  END,
  keepSessions,
  START,
  storedSessions,
  withWaiting,
  type ShownSession,
  type Step,
} from './offlineSessions'
import RecordSessionDialog from './RecordSessionDialog.vue'
import { plusDays, STATUS_COLORS, therapyName } from './schedule'

/**
 * The signed-in therapist's sessions of one day, in order, with what to look out for (AHMS-65), and where they are
 * started and ended (AHMS-69). Without a connection it shows the days kept on this computer and saves the record here.
 */
const props = defineProps<{ api?: TherapyScheduleApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createTherapyScheduleApi()
const { t, locale } = useI18n()
const online = useOnline()
const auth = useAuthStore()
/** Only asked whether this computer may save: the steps are saved by the window that records them. */
const outbox = useOfflineAction({ mode: 'OFFLINE_OK', entity: 'therapy_session', type: START })
/** An offline session has no server token, whatever the browser says about the network. */
const offline = computed(() => !online.value || auth.offline)
const lang = computed(() => locale.value as LocaleCode)
const genders = useReferenceList('gender', props.refApi)

const date = ref(hospitalToday())
const sessions = ref<ShownSession[] | null>(null)
const failure = ref('')
const busy = ref(false)
const recording = ref<ShownSession | null>(null)
/** The last record: sent, or saved on this computer. */
const saved = ref<'sent' | 'queued' | null>(null)
/** Counts loads; an answer to an older one is dropped. */
let loads = 0

const genderLabel = (code: string) =>
  genders.options.value.find((option) => option.value === code)?.title ?? code

/** From the server, or from this computer when the server cannot be reached and the store is open. */
async function load(wanted: string, turn: number): Promise<ShownSession[] | null> {
  if (!offline.value) {
    try {
      const list = await api.mine(wanted)
      if (!outbox.allowed.value) return list
      if (turn === loads) await keepSessions(wanted, () => list)
      return await withWaiting(list)
    } catch (error) {
      if (!unanswered(error) || !outbox.allowed.value) throw error
    }
  }
  if (!outbox.allowed.value) return null
  const stored = await storedSessions(wanted)
  return stored && (await withWaiting(stored))
}

async function show(wanted: string) {
  const turn = ++loads
  date.value = wanted
  busy.value = true
  failure.value = ''
  try {
    const list = await load(wanted, turn)
    if (turn !== loads) return
    sessions.value = list
    if (!list) failure.value = 'mySessions.notStored'
  } catch (error) {
    if (turn !== loads) return
    sessions.value = null
    failure.value = errorKey(error)
  } finally {
    if (turn === loads) busy.value = false
  }
}

/** What a refused step tried, on which session. */
function tried(type: string, step: Partial<SessionEnd> & { sessionId: number }) {
  const session = sessions.value?.find((found) => found.id === step.sessionId)
  const on = session
    ? `${shortTime(session.time)} ${session.patientName} (${session.pid})`
    : t('mySessions.unknownSession')
  const what =
    type === END
      ? `${t('mySessions.end')}, ${t(`therapySchedule.status.${step.outcome}`)}`
      : t('mySessions.start')
  return `${on}: ${what}`
}

/** One that is running can be ended on a later day; the others are recorded on their own day. */
const recordable = (session: ShownSession) =>
  session.status === 'IN_PROGRESS' ||
  (session.status === 'SCHEDULED' && date.value === hospitalToday())

async function done(queued: boolean, step: Step) {
  const id = recording.value?.id
  recording.value = null
  saved.value = queued ? 'queued' : 'sent'
  // At once, because the connection may be gone before the list is read again.
  if (!queued && outbox.allowed.value)
    await keepSessions(date.value, (kept) =>
      kept.map((session) => (session.id === id ? { ...session, ...step } : session)),
    )
  await show(date.value)
}

function move(wanted: string) {
  saved.value = null
  void show(wanted)
}

onMounted(() => show(date.value))
// The connection changed, the store was opened, or the server's list arrived after an upload.
watch([offline, outbox.allowed, pulledPages], () => show(date.value))
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('mySessions.title') }}</h1>
  <v-alert v-if="offline" type="warning" class="mb-4" data-test="offline">{{
    t(outbox.allowed.value ? 'mySessions.offlineQueue' : 'mySessions.offline')
  }}</v-alert>
  <v-alert v-if="saved" type="success" class="mb-4" :data-test="saved">{{
    t(saved === 'queued' ? 'mySessions.queued' : 'mySessions.saved')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <RefusedChanges :types="[START, END]" :what="tried" @found="show(date)" />
  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <v-btn
      variant="outlined"
      :disabled="busy"
      data-test="previous"
      @click="move(plusDays(date, -1))"
      >{{ t('therapySchedule.previous') }}</v-btn
    >
    <v-btn variant="outlined" :disabled="busy" data-test="today" @click="move(hospitalToday())">{{
      t('therapySchedule.today')
    }}</v-btn>
    <v-btn variant="outlined" :disabled="busy" data-test="next" @click="move(plusDays(date, 1))">{{
      t('therapySchedule.next')
    }}</v-btn>
    <v-text-field
      :model-value="date"
      type="date"
      :label="t('therapySchedule.date')"
      :disabled="busy"
      hide-details
      max-width="200"
      data-test="date"
      @change="move(($event.target as HTMLInputElement).value || date)"
    />
  </div>
  <p v-if="sessions && !sessions.length" data-test="empty">{{ t('mySessions.empty') }}</p>
  <v-timeline v-if="sessions?.length" side="end" density="compact" truncate-line="both">
    <v-timeline-item
      v-for="session in sessions"
      :key="session.id"
      :dot-color="STATUS_COLORS[session.status] ?? 'grey'"
      size="small"
      data-test="session"
    >
      <strong>{{ shortTime(session.time) }} – {{ shortTime(session.endsAt) }}</strong>
      · {{ session.roomName }} · {{ t(`therapySchedule.status.${session.status}`) }}
      <div>
        {{ session.patientName }} ({{ session.pid }}) · {{ genderLabel(session.sexCode) }},
        {{ t('mySessions.age', { n: formatNumber(session.age, lang) }) }}
      </div>
      <div>{{ therapyName(lang, session) }}</div>
      <div class="d-flex flex-wrap ga-2 align-center mt-1">
        <AllergyChips :status="session.allergyStatus" :allergies="session.allergies" />
        <v-chip v-if="session.sessionsLeft !== null" size="small" data-test="left">{{
          t('mySessions.left', { n: formatNumber(session.sessionsLeft, lang) })
        }}</v-chip>
        <v-chip v-if="session.waiting" size="small" color="warning" data-test="waiting">{{
          t('mySessions.waiting')
        }}</v-chip>
      </div>
      <v-alert
        v-if="session.ruleMissed"
        type="warning"
        density="compact"
        class="mt-2"
        data-test="rule-missed"
        >{{ t(`mySessions.ruleMissed.${session.ruleMissed}`) }}</v-alert
      >
      <v-btn
        v-if="recordable(session)"
        class="mt-2"
        size="small"
        color="primary"
        :disabled="busy || (offline && !outbox.allowed.value)"
        :aria-label="t('mySessions.recordOf', { name: session.patientName })"
        :data-test="`record-${session.id}`"
        @click="recording = session"
        >{{ t(session.status === 'SCHEDULED' ? 'mySessions.start' : 'mySessions.end') }}</v-btn
      >
    </v-timeline-item>
  </v-timeline>
  <RecordSessionDialog
    v-if="recording"
    :api="api"
    :ref-api="props.refApi"
    :session="recording"
    :offline="offline"
    @close="recording = null"
    @saved="done"
  />
</template>
