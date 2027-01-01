<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { hospitalToday } from '../price-list/priceFields'
import type { ReferenceDataApi } from '../reference-data/api'
import { errorKey } from '../settings/formatError'
import { shortTime } from '../treatment-plans/planForm'
import {
  createTherapyScheduleApi,
  type ScheduleDay,
  type Session,
  type TherapyScheduleApi,
} from './api'
import BookSessionDialog from './BookSessionDialog.vue'
import {
  cellOf,
  columns,
  plusDays,
  rowsOf,
  STATUS_COLORS,
  therapyName,
  type View,
} from './schedule'
import SessionDialog from './SessionDialog.vue'

/** One day of therapy sessions, by room or by therapist (AHMS-65). */
const props = defineProps<{ api?: TherapyScheduleApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createTherapyScheduleApi()
const VIEWS: View[] = ['room', 'therapist']

const { t, locale } = useI18n()
const online = useOnline()
const lang = computed(() => locale.value as LocaleCode)

const date = ref(hospitalToday())
const view = ref<View>('room')
const day = ref<ScheduleDay | null>(null)
const failure = ref('')
const done = ref('')
const busy = ref(false)
const booking = ref<{ time: string; roomId: number | null; therapistId: number | null } | null>(
  null,
)
const opened = ref<Session | null>(null)

const past = computed(() => date.value < hospitalToday())
const heads = computed(() => (day.value ? columns(day.value, view.value) : []))
const rows = computed(() => {
  const shown = day.value
  if (!shown) return []
  return rowsOf(shown).map((time) => ({
    time,
    cells: heads.value.map((head) => ({ head, ...cellOf(shown, view.value, head.id, time) })),
  }))
})

async function load() {
  if (!date.value) return
  busy.value = true
  failure.value = ''
  try {
    day.value = await api.day(date.value)
  } catch (error) {
    day.value = null
    failure.value = errorKey(error)
  } finally {
    busy.value = false
  }
}

function show(wanted: string) {
  date.value = wanted
  done.value = ''
  return load()
}

function book(time: string, id: number) {
  done.value = ''
  booking.value = {
    time,
    roomId: view.value === 'room' ? id : null,
    therapistId: view.value === 'therapist' ? id : null,
  }
}

async function saved(message: string) {
  booking.value = null
  opened.value = null
  done.value = message
  await load()
}

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('therapySchedule.title') }}</h1>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('therapySchedule.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <v-alert v-if="done" type="success" class="mb-4" data-test="done">{{ t(done) }}</v-alert>

  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <v-btn
      variant="outlined"
      :disabled="busy || !online"
      data-test="previous"
      @click="show(plusDays(date, -1))"
      >{{ t('therapySchedule.previous') }}</v-btn
    >
    <v-btn
      variant="outlined"
      :disabled="busy || !online"
      data-test="today"
      @click="show(hospitalToday())"
      >{{ t('therapySchedule.today') }}</v-btn
    >
    <v-btn
      variant="outlined"
      :disabled="busy || !online"
      data-test="next"
      @click="show(plusDays(date, 1))"
      >{{ t('therapySchedule.next') }}</v-btn
    >
    <v-text-field
      :model-value="date"
      type="date"
      :label="t('therapySchedule.date')"
      :disabled="busy || !online"
      hide-details
      max-width="200"
      data-test="date"
      @change="show(($event.target as HTMLInputElement).value || date)"
    />
    <v-btn
      v-for="option in VIEWS"
      :key="option"
      :variant="view === option ? 'flat' : 'text'"
      :color="view === option ? 'primary' : undefined"
      :aria-pressed="view === option"
      :data-test="`view-${option}`"
      @click="view = option"
      >{{ t(`therapySchedule.view.${option}`) }}</v-btn
    >
  </div>

  <template v-if="day">
    <v-alert v-if="!day.slotTimes.length" type="info" class="mb-4" data-test="no-slots">{{
      t('therapySchedule.noSlots')
    }}</v-alert>
    <v-alert v-if="!heads.length" type="info" class="mb-4" :data-test="`no-${view}`">{{
      t(`therapySchedule.empty.${view}`)
    }}</v-alert>
    <p v-if="day.bufferMinutes !== null" class="mb-2" data-test="buffer">
      {{ t('therapySchedule.buffer', { n: formatNumber(day.bufferMinutes, lang) }) }}
    </p>
    <v-table v-if="heads.length && rows.length">
      <thead>
        <tr>
          <th scope="col">{{ t('therapySchedule.time') }}</th>
          <th v-for="head in heads" :key="head.id" scope="col" data-test="head">
            {{ head.name }}
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.time">
          <th scope="row">{{ row.time }}</th>
          <td
            v-for="cell in row.cells"
            :key="cell.head.id"
            :data-test="`cell-${cell.head.id}-${row.time}`"
          >
            <v-btn
              v-for="session in cell.starting"
              :key="session.id"
              size="small"
              variant="tonal"
              :color="STATUS_COLORS[session.status]"
              class="my-1 text-none"
              height="auto"
              data-test="session"
              @click="opened = session"
            >
              <span class="text-left py-1">
                {{ session.patientName }} ({{ session.pid }})<br />
                {{ therapyName(lang, session) }} · {{ shortTime(session.time) }} –
                {{ shortTime(session.endsAt) }}<br />
                {{ t(`therapySchedule.status.${session.status}`) }}
              </span>
            </v-btn>
            <span v-if="cell.taken" data-test="taken">{{ t('therapySchedule.taken') }}</span>
            <v-btn
              v-if="cell.free && cell.head.active && !past"
              size="small"
              variant="text"
              :disabled="!online"
              :aria-label="t('therapySchedule.bookAt', { name: cell.head.name, time: row.time })"
              data-test="book"
              @click="book(row.time, cell.head.id)"
              >{{ t('therapySchedule.book') }}</v-btn
            >
          </td>
        </tr>
      </tbody>
    </v-table>

    <BookSessionDialog
      v-if="booking"
      :api="api"
      :day="day"
      v-bind="booking"
      @close="booking = null"
      @saved="saved('therapySchedule.booked')"
    />
    <SessionDialog
      v-if="opened"
      :api="api"
      :ref-api="refApi"
      :day="day"
      :session="opened"
      @close="opened = null"
      @saved="saved('therapySchedule.left')"
    />
  </template>
</template>
