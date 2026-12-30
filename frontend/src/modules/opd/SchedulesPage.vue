<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { isLocaleCode } from '../../core/i18n'
import { formatDate } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import {
  type UpcomingLeave,
  createSchedulesApi,
  type ScheduleDay,
  type ScheduleDoctor,
  type SchedulesApi,
  type Session,
  type WeekSchedule,
} from './schedulesApi'

const props = defineProps<{ api?: SchedulesApi }>()
const api = props.api ?? createSchedulesApi()
const { t, te, locale } = useI18n()
const online = useOnline()

const WEEKDAYS = [1, 2, 3, 4, 5, 6, 7]
// As the server's request record.
const REASON_MAX = 500

const week = ref<WeekSchedule | null>(null)
const session = reactive({ doctorId: '', weekday: '1', start: '', end: '' })
const leave = reactive({ doctorId: '', from: '', to: '', reason: '' })
const busy = ref(false)
const error = ref<string | null>(null)
/** Field errors of the form that was last sent. */
const fields = ref<{ form: 'session' | 'leave'; keys: Record<string, string> } | null>(null)
const saved = ref<number | null>(null)

const date = (value: string) => formatDate(value, isLocaleCode(locale.value) ? locale.value : 'en')
const hours = (s: Session) => `${s.start.slice(0, 5)}–${s.end.slice(0, 5)}`
const sessionError = computed(() => (fields.value?.form === 'session' ? fields.value.keys : {}))
const leaveError = computed(() => (fields.value?.form === 'leave' ? fields.value.keys : {}))

/** Each doctor with what the clinic has of them today. */
const rooms = computed(() =>
  (week.value?.doctors ?? []).map((doctor) => {
    const today = doctor.days.find((d) => d.date === week.value?.today)
    const open = today && !today.onLeave ? today.sessions.map(hours).join(', ') : ''
    return { doctor, hours: open }
  }),
)

async function load() {
  week.value = await api.week()
}

/** Runs one change and reloads; `form` names the form whose field errors the server may answer with. */
async function change(action: () => Promise<void>, form: 'session' | 'leave') {
  if (busy.value || !online.value) return
  busy.value = true
  error.value = null
  fields.value = null
  saved.value = null
  try {
    await action()
    await load()
  } catch (e) {
    fields.value = { form, keys: fieldErrorKeys(e, te) }
    error.value = isConflict(e) ? 'schedules.overlap' : errorKey(e)
  } finally {
    busy.value = false
  }
}

const addSession = () =>
  change(async () => {
    await api.addSession(Number(session.doctorId), {
      weekday: Number(session.weekday),
      start: session.start,
      end: session.end,
    })
    session.start = ''
    session.end = ''
  }, 'session')

const removeSession = (id: number) => change(() => api.removeSession(id), 'session')

const addLeave = () =>
  change(async () => {
    const result = await api.addLeave(Number(leave.doctorId), {
      from: leave.from,
      to: leave.to,
      reason: leave.reason.trim(),
    })
    saved.value = result.toMove
    Object.assign(leave, { from: '', to: '', reason: '' })
  }, 'leave')

/** The leave waiting for its second click. */
const cancelling = ref<number | null>(null)

/** The button that was clicked is gone afterwards, so the focus is put on the one that took its place. */
async function askToCancel(id: number | null, focus: string) {
  cancelling.value = id
  await nextTick()
  document.querySelector<HTMLElement>(`[data-test="${focus}"]`)?.focus()
}

const leaveLabel = (key: string, l: UpcomingLeave) =>
  t(key, { name: l.doctorName, from: date(l.from), to: date(l.to) })

const cancelLeave = (id: number) =>
  change(async () => {
    await api.cancelLeave(id)
    cancelling.value = null
  }, 'leave')

const removeLabel = (doctor: ScheduleDoctor, day: number, s: Session) =>
  t('schedules.removeSession', {
    day: t(`schedules.weekday.${day}`),
    time: hours(s),
    name: doctor.name,
  })
// A removed session can leave bookings behind, which still have to be seen.
const showsBooked = (day: ScheduleDay) =>
  !day.onLeave && (day.sessions.length > 0 || day.booked > 0)
const isEmpty = (day: ScheduleDay) => !day.onLeave && !showsBooked(day)

onMounted(() =>
  load().catch((e) => {
    error.value = errorKey(e)
  }),
)
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('schedules.title') }}</h1>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ t(error) }}</v-alert>
  <v-alert v-if="saved !== null" type="success" class="mb-4" data-test="saved">{{
    saved > 0 ? t('schedules.leaveSaved', { count: saved }) : t('schedules.leaveSavedNone')
  }}</v-alert>

  <template v-if="week">
    <v-card class="pa-4 mb-4">
      <h2 class="text-h6 mb-2">{{ t('schedules.week') }}</h2>
      <p v-if="week.doctors.length === 0" data-test="no-doctors">{{ t('schedules.noDoctors') }}</p>
      <v-table v-else density="compact">
        <thead>
          <tr>
            <th scope="col">{{ t('schedules.doctor') }}</th>
            <th
              v-for="(day, index) in week.doctors[0]!.days"
              :key="day.date"
              scope="col"
              :data-test="`day-${index + 1}`"
            >
              {{ t(`schedules.weekday.${index + 1}`) }}
              <div class="text-caption">{{ date(day.date) }}</div>
              <strong v-if="day.date === week.today">{{ t('schedules.today') }}</strong>
            </th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="doctor in week.doctors" :key="doctor.doctorId">
            <th scope="row">
              {{ doctor.name }}
              <div v-if="doctor.room" class="text-caption">
                {{ t('schedules.room') }} {{ doctor.room }}
              </div>
            </th>
            <td
              v-for="(day, index) in doctor.days"
              :key="day.date"
              :data-test="`cell-${doctor.doctorId}-${index + 1}`"
            >
              <div v-if="day.onLeave">{{ t('schedules.onLeave') }}</div>
              <template v-else-if="isEmpty(day)">—</template>
              <!-- Sessions repeat weekly, so a day on leave can still lose one. -->
              <div v-for="s in day.sessions" :key="s.id" class="text-no-wrap">
                <span v-if="!day.onLeave">{{ hours(s) }}</span>
                <v-btn
                  variant="text"
                  size="x-small"
                  :disabled="!online || busy"
                  :data-test="`remove-${s.id}`"
                  :aria-label="removeLabel(doctor, index + 1, s)"
                  @click="removeSession(s.id)"
                  >{{ t('schedules.remove') }}
                  <template v-if="day.onLeave">{{ s.start.slice(0, 5) }}</template></v-btn
                >
              </div>
              <div v-if="showsBooked(day)" class="text-caption">
                {{ t('schedules.booked', { count: day.booked }) }}
              </div>
            </td>
          </tr>
        </tbody>
      </v-table>
    </v-card>

    <v-row class="mb-2">
      <v-col cols="12" md="6">
        <v-card class="pa-4">
          <h2 class="text-h6 mb-2">{{ t('schedules.addSession') }}</h2>
          <form data-test="session-form" @submit.prevent="addSession">
            <label class="schedules-field">
              {{ t('schedules.doctor') }}
              <select v-model="session.doctorId" required data-test="session-doctor">
                <option value="">{{ t('schedules.choose') }}</option>
                <option v-for="d in week.doctors" :key="d.doctorId" :value="String(d.doctorId)">
                  {{ d.name }}
                </option>
              </select>
            </label>
            <label class="schedules-field">
              {{ t('schedules.weekdayLabel') }}
              <select v-model="session.weekday" data-test="weekday">
                <option v-for="day in WEEKDAYS" :key="day" :value="String(day)">
                  {{ t(`schedules.weekday.${day}`) }}
                </option>
              </select>
            </label>
            <label class="schedules-field">
              {{ t('schedules.start') }}
              <input v-model="session.start" type="time" required data-test="start" />
              <span v-if="sessionError.start" class="text-error">{{ t(sessionError.start) }}</span>
            </label>
            <label class="schedules-field">
              {{ t('schedules.end') }}
              <input v-model="session.end" type="time" required data-test="end" />
              <span v-if="sessionError.end" class="text-error">{{ t(sessionError.end) }}</span>
            </label>
            <v-btn type="submit" color="primary" :disabled="!online || busy">{{
              t('schedules.addSession')
            }}</v-btn>
          </form>
        </v-card>
      </v-col>
      <v-col cols="12" md="6">
        <v-card class="pa-4">
          <h2 class="text-h6 mb-2">{{ t('schedules.addLeave') }}</h2>
          <form data-test="leave-form" @submit.prevent="addLeave">
            <label class="schedules-field">
              {{ t('schedules.doctor') }}
              <select v-model="leave.doctorId" required data-test="leave-doctor">
                <option value="">{{ t('schedules.choose') }}</option>
                <option v-for="d in week.doctors" :key="d.doctorId" :value="String(d.doctorId)">
                  {{ d.name }}
                </option>
              </select>
            </label>
            <label class="schedules-field">
              {{ t('schedules.from') }}
              <input v-model="leave.from" type="date" :min="week.today" required data-test="from" />
              <span v-if="leaveError.from" class="text-error">{{ t(leaveError.from) }}</span>
            </label>
            <label class="schedules-field">
              {{ t('schedules.to') }}
              <input
                v-model="leave.to"
                type="date"
                :min="leave.from || week.today"
                required
                data-test="to"
              />
              <span v-if="leaveError.to" class="text-error">{{ t(leaveError.to) }}</span>
            </label>
            <label class="schedules-field">
              {{ t('schedules.reason') }}
              <input v-model="leave.reason" :maxlength="REASON_MAX" required data-test="reason" />
              <span v-if="leaveError.reason" class="text-error">{{ t(leaveError.reason) }}</span>
            </label>
            <v-btn type="submit" color="primary" :disabled="!online || busy">{{
              t('schedules.addLeave')
            }}</v-btn>
          </form>
        </v-card>
      </v-col>
    </v-row>

    <v-card class="pa-4 mb-4">
      <h2 class="text-h6 mb-2">{{ t('schedules.upcoming') }}</h2>
      <p v-if="week.upcomingLeave.length === 0">{{ t('schedules.noLeave') }}</p>
      <ul v-else class="schedules-leave">
        <li v-for="l in week.upcomingLeave" :key="l.id" :data-test="`leave-${l.id}`">
          <strong>{{ l.doctorName }}</strong> · {{ date(l.from) }} – {{ date(l.to) }} ·
          {{ l.reason }} ·
          {{ l.toMove > 0 ? t('schedules.toMove', { count: l.toMove }) : t('schedules.noClashes') }}
          <template v-if="cancelling === l.id">
            <v-btn
              variant="text"
              size="small"
              color="error"
              :disabled="!online || busy"
              :data-test="`confirm-cancel-${l.id}`"
              :aria-label="leaveLabel('schedules.confirmCancelLeaveOf', l)"
              @click="cancelLeave(l.id)"
              >{{ t('schedules.confirmCancelLeave') }}</v-btn
            >
            <v-btn
              variant="text"
              size="small"
              :data-test="`keep-leave-${l.id}`"
              :aria-label="leaveLabel('schedules.keepLeaveOf', l)"
              @click="askToCancel(null, `cancel-leave-${l.id}`)"
              >{{ t('schedules.keepLeave') }}</v-btn
            >
          </template>
          <v-btn
            v-else
            variant="text"
            size="small"
            :disabled="!online || busy"
            :data-test="`cancel-leave-${l.id}`"
            :aria-label="leaveLabel('schedules.cancelLeaveOf', l)"
            @click="askToCancel(l.id, `keep-leave-${l.id}`)"
            >{{ t('schedules.cancelLeave') }}</v-btn
          >
        </li>
      </ul>
    </v-card>

    <v-card class="pa-4">
      <h2 class="text-h6 mb-2">{{ t('schedules.rooms') }}</h2>
      <v-table density="compact">
        <thead>
          <tr>
            <th scope="col">{{ t('schedules.room') }}</th>
            <th scope="col">{{ t('schedules.name') }}</th>
            <th scope="col">{{ t('schedules.doctorTitle') }}</th>
            <th scope="col">{{ t('schedules.registrationNumber') }}</th>
            <th scope="col">{{ t('schedules.hours') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="row in rooms"
            :key="row.doctor.doctorId"
            :data-test="`room-${row.doctor.doctorId}`"
          >
            <td>{{ row.doctor.room ?? '—' }}</td>
            <td>{{ row.doctor.name }}</td>
            <td>{{ row.doctor.title }}</td>
            <td>{{ row.doctor.registrationNumber }}</td>
            <td>{{ row.hours || t('schedules.closed') }}</td>
          </tr>
        </tbody>
      </v-table>
    </v-card>
  </template>
</template>

<style scoped>
.schedules-field {
  display: block;
  max-width: 480px;
  margin-bottom: 8px;
}
.schedules-field input,
.schedules-field select {
  display: block;
  width: 100%;
  border: 1px solid currentcolor;
  border-radius: 4px;
  padding: 6px 8px;
}
.schedules-leave {
  list-style: none;
  padding: 0;
}
</style>
