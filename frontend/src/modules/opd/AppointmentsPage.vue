<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import type { LocaleCode } from '../../core/i18n'
import { formatDate } from '../../core/i18n/formats'
import { createPatientsApi, type PatientsApi, type PatientSummary } from '../patients/api'
import { createQueueApi, type QueueApi } from '../queue/api'
import type { VisitType } from '../queue/types'
import type { ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { PATIENT_TYPES } from '../registration/form'
import { errorKey } from '../settings/formatError'
import {
  createAppointmentsApi,
  type Appointment,
  type AppointmentsApi,
  type Calendar,
  type CalendarColumn,
  type CalendarDoctor,
  type CalendarSpan,
} from './appointmentsApi'
import { hospitalDate } from './offlineWalkIn'

const props = defineProps<{
  api?: AppointmentsApi
  queueApi?: Pick<QueueApi, 'checkIn'>
  patientsApi?: PatientsApi
  referenceApi?: ReferenceDataApi
}>()
const api = props.api ?? createAppointmentsApi()
const queueApi = props.queueApi ?? createQueueApi()
const patientsApi = props.patientsApi ?? createPatientsApi()
const { t, locale } = useI18n()
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const reasons = useReferenceList('appointment_cancel_reason', props.referenceApi)

/** The same limits as the server's requests, and the search length of the walk-in screen. */
const TEXT_MAX = 500
const MIN_SEARCH_LENGTH = 2
const DAYS_IN_WEEK = 7
const SPANS: CalendarSpan[] = ['DAY', 'WEEK']

const date = ref(hospitalDate())
const view = ref<CalendarSpan>('DAY')
/** Null shows every doctor, in the day view only. */
const doctorId = ref<number | null>(null)
const calendar = ref<Calendar | null>(null)
const busy = ref(false)
/** Kept as keys, so that a message follows a change of language. */
type Message = { key: string; params?: Record<string, string> }
const error = ref<string | null>(null)
const notice = ref<Message | null>(null)

/** Booking needs a patient, and finding one needs the right to see patients. */
const canBook = computed(() => auth.has('patient.view'))

const short = (time: string) => time.slice(0, 5)
const day = (value: string) => formatDate(value, locale.value as LocaleCode)

const columns = computed(() => calendar.value?.columns ?? [])
const times = computed(() =>
  [
    ...new Set(
      columns.value.flatMap((c) => [
        ...c.freeSlots.map(short),
        ...c.appointments.map((a) => short(a.time)),
      ]),
    ),
  ].sort(),
)
const doctors = computed(() => calendar.value?.doctors ?? [])
const doctorOf = (id: number) => doctors.value.find((d) => d.doctorId === id)
const doctorName = (d: CalendarDoctor) => [d.title, d.name].filter(Boolean).join(' ')
const nameOf = (id: number) => {
  const doctor = doctorOf(id)
  return doctor ? doctorName(doctor) : ''
}
const doctorItems = computed(() =>
  doctors.value.map((d) => ({ value: d.doctorId, title: doctorName(d) })),
)
const filterItems = computed(() => [
  ...(view.value === 'DAY' ? [{ value: null, title: t('appointments.allDoctors') }] : []),
  ...doctorItems.value,
])
const types = computed(() =>
  PATIENT_TYPES.map((value) => ({ value, title: t(`queue.visitType.${value}`) })),
)

function clinic(column: CalendarColumn) {
  if (column.onLeave) return t('appointments.onLeave')
  if (column.sessions.length === 0) return t('appointments.noClinic')
  return column.sessions.map((s) => `${short(s.start)}–${short(s.end)}`).join(', ')
}

const freeAt = (column: CalendarColumn, time: string) =>
  column.freeSlots.find((slot) => short(slot) === time)
const appointmentsAt = (column: CalendarColumn, time: string) =>
  column.appointments.filter((a) => short(a.time) === time)

/** The server's field errors name what was refused; each has its own words here. */
function message(e: unknown) {
  const fields = e instanceof ApiRequestError ? e.apiError.fieldErrors.map((f) => f.field) : []
  if (fields.includes('tokenSlot')) return 'appointments.noSlotLength'
  if (fields.includes('time')) return 'appointments.notFree'
  if (e instanceof ApiRequestError && e.status === 409) return 'appointments.changed'
  return errorKey(e)
}

/** Counts loads; an answer to an older one is dropped. */
let loadSeq = 0

async function load() {
  const seq = ++loadSeq
  try {
    const loaded = await api.calendar(date.value, view.value, doctorId.value)
    if (seq !== loadSeq) return
    calendar.value = loaded
    refreshSelected()
  } catch (e) {
    if (seq !== loadSeq) return
    calendar.value = null
    error.value = message(e)
  }
}

function show() {
  // A date input can be emptied; there is no calendar without a day.
  if (!date.value) date.value = hospitalDate()
  error.value = null
  notice.value = null
  closePanel()
  void load()
}

function step(direction: number) {
  const next = new Date(`${date.value}T00:00:00Z`)
  next.setUTCDate(next.getUTCDate() + direction * (view.value === 'WEEK' ? DAYS_IN_WEEK : 1))
  date.value = next.toISOString().slice(0, 10)
  show()
}

function today() {
  date.value = hospitalDate()
  show()
}

function setView(next: CalendarSpan) {
  view.value = next
  if (next === 'WEEK' && doctorId.value === null)
    doctorId.value = doctors.value[0]?.doctorId ?? null
  // With no doctor at all there is no week to show.
  if (next === 'WEEK' && doctorId.value === null) view.value = 'DAY'
  show()
}

// ----- The open panel: a new booking, or one appointment -----

const booking = ref(false)
const selected = ref<{ entry: Appointment; column: CalendarColumn } | null>(null)
const action = ref<'move' | 'cancel' | null>(null)

const query = ref('')
const found = ref<PatientSummary[] | null>(null)
type ChosenPatient = Pick<PatientSummary, 'id' | 'pid' | 'name' | 'patientType'>
const patient = ref<ChosenPatient | null>(null)
const slot = ref<{ doctorId: number | null; date: string; time: string | null }>({
  doctorId: null,
  date: '',
  time: null,
})
const freeTimes = ref<string[]>([])
const visitType = ref<VisitType | null>(null)
const typeReason = ref('')
const reason = ref('')
const reasonCode = ref<string | null>(null)

const slotItems = computed(() => freeTimes.value.map((value) => ({ value, title: short(value) })))
const typeChanged = computed(() => !!patient.value && visitType.value !== patient.value.patientType)
const slotChosen = computed(() => slot.value.doctorId !== null && slot.value.time !== null)
const canSaveBooking = computed(
  () =>
    !!patient.value && slotChosen.value && (!typeChanged.value || typeReason.value.trim() !== ''),
)

/** Counts slot loads; an answer for an earlier doctor or date is dropped. */
let slotSeq = 0

async function loadSlots() {
  const seq = ++slotSeq
  const { doctorId: doctor, date: on } = slot.value
  freeTimes.value = []
  if (doctor === null || !on) return
  try {
    const free = await api.slots(doctor, on)
    if (seq !== slotSeq) return
    freeTimes.value = free
    // Taken by another computer since it was chosen.
    if (slot.value.time !== null && !free.includes(slot.value.time)) slot.value.time = null
  } catch (e) {
    if (seq === slotSeq) error.value = message(e)
  }
}

function setSlot(doctor: number | null, on: string, time: string | null = null) {
  slot.value = { doctorId: doctor, date: on, time }
  void loadSlots()
}

function closePanel() {
  booking.value = false
  selected.value = null
  action.value = null
}

function startBooking(doctor: number | null, on: string, time: string | null = null) {
  closePanel()
  error.value = null
  notice.value = null
  booking.value = true
  query.value = ''
  found.value = null
  patient.value = null
  typeReason.value = ''
  reason.value = ''
  setSlot(doctor, on, time)
}

/** A new booking from the button: today or the day shown, whichever is later. */
function newBooking() {
  const now = calendar.value?.today ?? hospitalDate()
  startBooking(
    doctorId.value ?? doctors.value[0]?.doctorId ?? null,
    date.value < now ? now : date.value,
  )
}

async function search() {
  const q = query.value.trim()
  if (q.length < MIN_SEARCH_LENGTH) return
  error.value = null
  try {
    const page = await patientsApi.search({ q, patientType: null, status: 'ACTIVE', page: 0 })
    found.value = page.items
  } catch (e) {
    error.value = message(e)
  }
}

function choose(chosen: ChosenPatient) {
  patient.value = chosen
  visitType.value = chosen.patientType as VisitType
  typeReason.value = ''
  found.value = null
}

/** The open appointment as the server now has it; its panel closes when it has left the calendar. */
function refreshSelected() {
  if (!selected.value) return
  const { id } = selected.value.entry
  for (const column of columns.value) {
    const entry = column.appointments.find((a) => a.id === id)
    if (entry) {
      selected.value = { entry, column }
      // A form for a change that is no longer possible goes with the old state.
      if (entry.status !== 'BOOKED') action.value = null
      return
    }
  }
  closePanel()
}

function openAppointment(entry: Appointment, column: CalendarColumn) {
  closePanel()
  error.value = null
  notice.value = null
  selected.value = { entry, column }
}

function startMove() {
  const { column } = selected.value!
  const now = calendar.value!.today
  action.value = 'move'
  setSlot(column.doctorId, column.date < now ? now : column.date)
}

function startCancel() {
  action.value = 'cancel'
  reasonCode.value = null
}

const open = computed(() => selected.value?.entry.status === 'BOOKED')
const isToday = computed(() => selected.value?.column.date === calendar.value?.today)

/** Runs one change, then shows the calendar as the server now has it, also after a refusal. */
async function change(run: () => Promise<Message>) {
  if (busy.value) return
  busy.value = true
  error.value = null
  notice.value = null
  try {
    notice.value = await run()
    closePanel()
  } catch (e) {
    error.value = message(e)
    void loadSlots()
  }
  await load()
  busy.value = false
}

function book() {
  if (!canSaveBooking.value) return
  const { doctorId: doctor, date: on, time } = slot.value
  void change(async () => {
    await api.book({
      patientId: patient.value!.id,
      doctorId: doctor!,
      date: on,
      time: time!,
      visitType: visitType.value!,
      typeReason: typeChanged.value ? typeReason.value.trim() : null,
      reason: reason.value.trim() || null,
    })
    date.value = on
    return { key: 'appointments.booked' }
  })
}

function reschedule() {
  if (!slotChosen.value) return
  const { id } = selected.value!.entry
  const { doctorId: doctor, date: on, time } = slot.value
  void change(async () => {
    await api.reschedule(id, { doctorId: doctor!, date: on, time: time! })
    date.value = on
    return { key: 'appointments.moved' }
  })
}

function cancel() {
  const code = reasonCode.value
  if (!code) return
  const { id } = selected.value!.entry
  void change(async () => {
    await api.cancel(id, code)
    return { key: 'appointments.cancelled' }
  })
}

function noShow() {
  const { id } = selected.value!.entry
  void change(async () => {
    await api.noShow(id)
    return { key: 'appointments.markedNoShow' }
  })
}

function checkIn() {
  const { id } = selected.value!.entry
  void change(async () => {
    const ticket = await queueApi.checkIn(id)
    return { key: 'appointments.checkedIn', params: { token: ticket.tokenNo } }
  })
}

/** Starts a booking for the patient named in the address, as the registration screen sends them here. */
async function preselect() {
  const passed = route.query.patient
  if (passed === undefined) return
  // Taken out of the address, so that a reload does not start the booking again.
  void router.replace({ query: {} })
  const id = Number(passed)
  if (!canBook.value || !Number.isSafeInteger(id) || id <= 0) return
  // What the user has opened in the meantime wins over the passed patient.
  const untouched = () => !booking.value && !selected.value
  try {
    const p = await patientsApi.get(id)
    // With no calendar there is no doctor to book; the load has already said why.
    if (!untouched() || !calendar.value) return
    const name = [p.firstName, p.lastName].filter(Boolean).join(' ')
    newBooking()
    choose({ id: p.id, pid: p.pid, name, patientType: p.patientType })
  } catch (e) {
    if (untouched()) error.value = message(e)
  }
}

onMounted(async () => {
  await load()
  await preselect()
})
</script>

<template>
  <div class="d-flex flex-wrap align-center ga-3 mb-4">
    <h1 class="text-h4 flex-grow-1">{{ t('appointments.title') }}</h1>
    <v-btn v-if="canBook" color="primary" data-test="new" :disabled="busy" @click="newBooking">{{
      t('appointments.new')
    }}</v-btn>
  </div>

  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ t(error) }}</v-alert>
  <v-alert v-if="notice" type="success" class="mb-4" data-test="notice">{{
    t(notice.key, notice.params ?? {})
  }}</v-alert>

  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <v-btn variant="outlined" data-test="previous" :disabled="busy" @click="step(-1)">{{
      t('appointments.previous')
    }}</v-btn>
    <v-btn variant="outlined" data-test="today" :disabled="busy" @click="today">{{
      t('appointments.today')
    }}</v-btn>
    <v-btn variant="outlined" data-test="next" :disabled="busy" @click="step(1)">{{
      t('appointments.next')
    }}</v-btn>
    <v-text-field
      v-model="date"
      type="date"
      data-test="date"
      :disabled="busy"
      :label="t('appointments.date')"
      hide-details
      style="max-width: 200px"
      @change="show"
    />
    <v-btn
      v-for="span in SPANS"
      :key="span"
      :variant="view === span ? 'flat' : 'text'"
      :color="view === span ? 'primary' : undefined"
      :aria-pressed="view === span"
      :data-test="`view-${span}`"
      :disabled="busy"
      @click="setView(span)"
      >{{ t(`appointments.view.${span}`) }}</v-btn
    >
    <v-select
      v-model="doctorId"
      :items="filterItems"
      data-test="doctor-filter"
      :disabled="busy"
      :label="t('appointments.doctor')"
      hide-details
      style="min-width: 220px; max-width: 320px"
      @update:model-value="show"
    />
  </div>

  <v-card v-if="booking" class="pa-4 mb-4" data-test="booking">
    <h2 class="text-h6 mb-2">{{ t('appointments.new') }}</h2>
    <div v-if="patient" class="d-flex flex-wrap align-center ga-3 mb-3">
      <strong>{{ patient.name }}</strong>
      <span>{{ patient.pid }}</span>
      <v-btn
        size="small"
        variant="text"
        data-test="change-patient"
        :disabled="busy"
        @click="patient = null"
        >{{ t('walkIn.change') }}</v-btn
      >
    </div>
    <template v-else>
      <form class="d-flex flex-wrap ga-2" data-test="search-form" @submit.prevent="search">
        <v-text-field
          v-model="query"
          data-test="query"
          :label="t('patients.search')"
          style="min-width: 240px"
        />
        <v-btn type="submit">{{ t('patients.find') }}</v-btn>
        <v-btn
          v-if="auth.has('patient.create')"
          variant="outlined"
          :to="{ name: 'register-patient' }"
          >{{ t('appointments.registerFirst') }}</v-btn
        >
      </form>
      <p v-if="found && found.length === 0">{{ t('patients.empty') }}</p>
      <v-list v-else-if="found">
        <v-list-item
          v-for="p in found"
          :key="p.id"
          :data-test="`patient-${p.id}`"
          @click="choose(p)"
        >
          {{ p.name }} ({{ p.pid }})
        </v-list-item>
      </v-list>
    </template>

    <form data-test="booking-form" @submit.prevent="book">
      <v-row>
        <v-col cols="12" lg="4">
          <v-select
            :model-value="slot.doctorId"
            :items="doctorItems"
            :label="t('appointments.doctor')"
            @update:model-value="(value: number) => setSlot(value, slot.date)"
          />
        </v-col>
        <v-col cols="12" lg="4">
          <v-text-field
            type="date"
            :model-value="slot.date"
            :min="calendar?.today"
            :label="t('appointments.date')"
            @update:model-value="(value: string) => setSlot(slot.doctorId, value)"
          />
        </v-col>
        <v-col cols="12" lg="4">
          <v-select
            v-model="slot.time"
            :items="slotItems"
            :label="t('appointments.time')"
            :no-data-text="t('appointments.noFree')"
          />
        </v-col>
      </v-row>
      <v-select v-model="visitType" :items="types" :disabled="!patient" :label="t('queue.type')" />
      <v-text-field
        v-if="typeChanged"
        v-model="typeReason"
        :maxlength="TEXT_MAX"
        :label="t('walkIn.reason')"
      />
      <v-text-field v-model="reason" :maxlength="TEXT_MAX" :label="t('appointments.reason')" />
      <div class="d-flex flex-wrap ga-2">
        <v-btn type="submit" color="primary" :disabled="!canSaveBooking || busy">{{
          t('appointments.book')
        }}</v-btn>
        <v-btn variant="text" :disabled="busy" @click="closePanel">{{
          t('appointments.close')
        }}</v-btn>
      </div>
    </form>
  </v-card>

  <v-card v-if="selected" class="pa-4 mb-4" data-test="detail">
    <h2 class="text-h6 mb-2">{{ selected.entry.patientName }} ({{ selected.entry.pid }})</h2>
    <p>
      {{ day(selected.column.date) }} {{ short(selected.entry.time) }} ·
      {{ nameOf(selected.column.doctorId) }}
    </p>
    <p>{{ t(`appointments.status.${selected.entry.status}`) }}</p>
    <p>{{ t(`queue.visitType.${selected.entry.visitType}`) }}</p>
    <p v-if="selected.entry.reason">{{ selected.entry.reason }}</p>
    <div class="d-flex flex-wrap ga-2 mt-2">
      <template v-if="open">
        <v-btn
          v-if="isToday"
          color="primary"
          data-test="check-in"
          :disabled="busy"
          @click="checkIn"
          >{{ t('queue.checkIn') }}</v-btn
        >
        <v-btn variant="outlined" data-test="reschedule" :disabled="busy" @click="startMove">{{
          t('appointments.reschedule')
        }}</v-btn>
        <v-btn
          v-if="isToday"
          variant="outlined"
          data-test="no-show"
          :disabled="busy"
          @click="noShow"
          >{{ t('appointments.noShow') }}</v-btn
        >
        <v-btn
          variant="outlined"
          color="error"
          data-test="cancel"
          :disabled="busy"
          @click="startCancel"
          >{{ t('appointments.cancel') }}</v-btn
        >
      </template>
      <v-btn
        v-if="canBook"
        variant="text"
        :to="{ name: 'patient-profile', params: { id: selected.entry.patientId } }"
        >{{ t('appointments.openPatient') }}</v-btn
      >
      <v-btn variant="text" :disabled="busy" @click="closePanel">{{
        t('appointments.close')
      }}</v-btn>
    </div>

    <form v-if="action === 'move'" class="mt-3" data-test="move-form" @submit.prevent="reschedule">
      <v-row>
        <v-col cols="12" lg="4">
          <v-select
            :model-value="slot.doctorId"
            :items="doctorItems"
            :label="t('appointments.doctor')"
            @update:model-value="(value: number) => setSlot(value, slot.date)"
          />
        </v-col>
        <v-col cols="12" lg="4">
          <v-text-field
            type="date"
            :model-value="slot.date"
            :min="calendar?.today"
            :label="t('appointments.date')"
            @update:model-value="(value: string) => setSlot(slot.doctorId, value)"
          />
        </v-col>
        <v-col cols="12" lg="4">
          <v-select
            v-model="slot.time"
            :items="slotItems"
            data-test="move-time"
            :label="t('appointments.time')"
            :no-data-text="t('appointments.noFree')"
          />
        </v-col>
      </v-row>
      <v-btn type="submit" color="primary" :disabled="!slotChosen || busy">{{
        t('appointments.move')
      }}</v-btn>
    </form>

    <form v-if="action === 'cancel'" class="mt-3" data-test="cancel-form" @submit.prevent="cancel">
      <v-alert v-if="reasons.failed.value" type="error" class="mb-2">{{
        t('appointments.noReasons')
      }}</v-alert>
      <v-select
        v-model="reasonCode"
        :items="reasons.options.value"
        data-test="cancel-reason"
        :label="t('appointments.cancelReason')"
      />
      <v-btn type="submit" color="error" :disabled="!reasonCode || busy">{{
        t('appointments.confirmCancel')
      }}</v-btn>
    </form>
  </v-card>

  <p v-if="calendar && columns.length === 0">{{ t('appointments.noDoctors') }}</p>
  <v-card v-else-if="calendar">
    <v-table>
      <thead>
        <tr>
          <th scope="col">{{ t('appointments.time') }}</th>
          <th v-for="c in columns" :key="`${c.doctorId}-${c.date}`" scope="col">
            <template v-if="view === 'DAY'">
              <div>{{ nameOf(c.doctorId) }}</div>
              <div v-if="doctorOf(c.doctorId)?.room" class="text-caption">
                {{ t('queue.room', { room: doctorOf(c.doctorId)!.room }) }}
              </div>
            </template>
            <div v-else>{{ day(c.date) }}</div>
            <div class="text-caption">{{ clinic(c) }}</div>
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-if="times.length === 0">
          <td :colspan="columns.length + 1">{{ t('appointments.empty') }}</td>
        </tr>
        <tr v-for="time in times" :key="time">
          <th scope="row">{{ time }}</th>
          <td v-for="c in columns" :key="`${c.doctorId}-${c.date}`">
            <v-btn
              v-for="a in appointmentsAt(c, time)"
              :key="a.id"
              variant="tonal"
              class="d-block my-1 text-none"
              :data-test="`appointment-${a.id}`"
              :disabled="busy"
              @click="openAppointment(a, c)"
              >{{ a.patientName }} · {{ t(`appointments.status.${a.status}`) }}</v-btn
            >
            <v-btn
              v-if="canBook && freeAt(c, time)"
              variant="text"
              size="small"
              :data-test="`free-${c.doctorId}-${c.date}-${time}`"
              :disabled="busy"
              :aria-label="
                t('appointments.bookAt', {
                  time,
                  date: day(c.date),
                  doctor: nameOf(c.doctorId),
                })
              "
              @click="startBooking(c.doctorId, c.date, freeAt(c, time))"
              >{{ t('appointments.bookSlot') }}</v-btn
            >
          </td>
        </tr>
      </tbody>
    </v-table>
  </v-card>
</template>
