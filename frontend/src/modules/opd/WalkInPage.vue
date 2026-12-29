<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, unanswered } from '../../core/http/apiError'
import { device } from '../../core/offline/device'
import { useOfflineAction } from '../../core/offline/useOfflineAction'
import { useOnline } from '../../core/useOnline'
import { createPatientsApi, type PatientsApi } from '../patients/api'
import TokenTicket from '../queue/TokenTicket.vue'
import type { VisitType } from '../queue/types'
import type { ReferenceDataApi } from '../reference-data/api'
import { PATIENT_TYPES } from '../registration/form'
import { errorKey } from '../settings/formatError'
import {
  createOpdApi,
  createQuickRegisterApi,
  type OpdApi,
  type QuickRegisterApi,
  type WalkInResult,
} from './api'
import {
  hasWaitingWalkIn,
  nextOfflineToken,
  hospitalDate,
  searchLocalPatients,
  storedDoctors,
  type LocalPatient,
  type OfflineDoctor,
} from './offlineWalkIn'
import QuickRegisterForm from './QuickRegisterForm.vue'

const props = defineProps<{
  api?: OpdApi
  patientsApi?: PatientsApi
  quickApi?: QuickRegisterApi
  referenceApi?: ReferenceDataApi
}>()
const api = props.api ?? createOpdApi()
const patientsApi = props.patientsApi ?? createPatientsApi()
const quickApi = props.quickApi ?? createQuickRegisterApi()
const { t } = useI18n()
const online = useOnline()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

type Chosen = LocalPatient

/** Saved here or by the server. Without a connection the number ahead is not known. */
type Done = Pick<WalkInResult, 'ticket' | 'estimatedWaitMinutes'> & { ahead: number | null }

const outbox = useOfflineAction<unknown>({
  mode: 'OFFLINE_OK',
  entity: 'visit',
  type: 'opd.walk-in',
})
/** An offline session has no server token, whatever the browser says about the network. */
const offline = computed(() => !online.value || auth.offline)
const cannotSave = computed(() => offline.value && !outbox.allowed.value)

/** A search starts at this many characters, as in the prototype. */
const MIN_SEARCH_LENGTH = 2
/** The same limit as the server's request. */
const TEXT_MAX = 500

const query = ref('')
const found = ref<Chosen[] | null>(null)
/** More patients match than the one page listed. */
const moreMatches = ref(false)
const registering = ref(false)
const patient = ref<Chosen | null>(null)
const visitType = ref<VisitType | null>(null)
const reason = ref('')
const complaint = ref('')
const doctors = ref<OfflineDoctor[]>([])
const doctorId = ref<number | null>(null)
const result = ref<Done | null>(null)
const printing = ref(false)
const busy = ref(false)
const error = ref<string | null>(null)

const typeChanged = computed(
  () => !!patient.value?.patientType && visitType.value !== patient.value.patientType,
)
const ready = computed(
  () =>
    !!patient.value &&
    visitType.value !== null &&
    doctorId.value !== null &&
    (!typeChanged.value || reason.value.trim() !== ''),
)
const types = computed(() =>
  PATIENT_TYPES.map((value) => ({ value, title: t(`queue.visitType.${value}`) })),
)

/** Whether a failed call to the server can be answered from this computer instead. */
const canFallBack = (e: unknown) => unanswered(e) && outbox.allowed.value

/** Counts doctor loads; an answer to an older one is dropped. */
let doctorSeq = 0

async function loadDoctors() {
  const seq = ++doctorSeq
  try {
    // With nothing stored for this user there is no one to choose.
    let list: OfflineDoctor[]
    if (offline.value) list = outbox.allowed.value ? await storedDoctors() : []
    else
      list = await api.doctors().catch((e) => {
        if (canFallBack(e)) return storedDoctors()
        throw e
      })
    if (seq === doctorSeq) doctors.value = list
  } catch (e) {
    if (seq === doctorSeq) error.value = t(errorKey(e))
  }
}

/** Counts searches; an answer to an older one is dropped. */
let searchSeq = 0

async function search() {
  const q = query.value.trim()
  const seq = ++searchSeq
  if (q.length < MIN_SEARCH_LENGTH) return
  error.value = null
  try {
    const page = offline.value
      ? null
      : await patientsApi.search({ q, patientType: null, status: 'ACTIVE', page: 0 }).catch((e) => {
          if (canFallBack(e)) return null
          throw e
        })
    // No page means this computer's own patients answer.
    const items = page ? page.items : await searchLocalPatients(q)
    if (seq !== searchSeq) return
    found.value = items
    moreMatches.value = !!page && page.totalItems > page.items.length
  } catch (e) {
    if (seq === searchSeq) error.value = t(errorKey(e))
  }
}

function choose(chosen: Chosen) {
  patient.value = chosen
  visitType.value = chosen.patientType as VisitType
  reason.value = ''
  found.value = null
  registering.value = false
}

/** Everything typed about one patient is dropped with that patient. */
function change() {
  patient.value = null
  visitType.value = null
  reason.value = ''
  complaint.value = ''
  error.value = null
}

/** Saves the walk-in on this computer with its own token, to be uploaded later. */
async function queueForUpload(
  author: string | undefined,
  doctor: OfflineDoctor,
  visit: { visitType: VisitType; reason: string | null; complaint: string | null },
) {
  const { pid } = patient.value!
  if (!device.value || !outbox.allowed.value) return
  const tokenNo = await nextOfflineToken(device.value.shortName)
  // Another user may have signed in while this waited; their store must not take this walk-in.
  if (auth.user?.id !== author) return
  const saved = await outbox.run({ pid, doctorId: doctor.doctorId, ...visit, tokenNo })
  if (!saved) return
  result.value = {
    ticket: {
      tokenId: 0,
      tokenNo,
      room: doctor.room,
      date: hospitalDate(),
      issuedAt: new Date().toISOString(),
    },
    ahead: null,
    estimatedWaitMinutes: null,
  }
}

async function issue() {
  if (busy.value || !ready.value || cannotSave.value) return
  busy.value = true
  error.value = null
  // Taken before the first wait: a change of connection or user changes what is on screen.
  const author = auth.user?.id
  const doctor = doctors.value.find((d) => d.doctorId === doctorId.value)!
  const visit = {
    visitType: visitType.value!,
    reason: typeChanged.value ? reason.value.trim() : null,
    complaint: complaint.value.trim() || null,
  }
  try {
    // A patient with only a temporary number is not on the server yet, connection or not.
    const { id, pid } = patient.value!
    // A walk-in still waiting to upload has already given this patient a token.
    if (outbox.allowed.value && (await hasWaitingWalkIn(pid))) error.value = t('walkIn.openVisit')
    else if (offline.value || id === undefined) await queueForUpload(author, doctor, visit)
    else {
      try {
        result.value = await api.walkIn({ patientId: id, doctorId: doctor.doctorId, ...visit })
      } catch (e) {
        // A reply lost after the server saved leaves a second entry, which the server refuses on upload.
        if (auth.user?.id !== author || !canFallBack(e)) throw e
        await queueForUpload(author, doctor, visit)
      }
    }
  } catch (e) {
    const status = e instanceof ApiRequestError ? e.status : 0
    error.value = t(
      status === 409 ? 'walkIn.openVisit' : status === 400 ? 'walkIn.refused' : errorKey(e),
    )
    // The doctor list may be what changed.
    await loadDoctors()
  }
  busy.value = false
}

function next() {
  change()
  result.value = null
  doctorId.value = null
  found.value = null
  query.value = ''
  void loadDoctors()
}

const doctorLine = (d: OfflineDoctor) =>
  [[d.title, d.name].filter(Boolean).join(' '), d.room ? t('queue.room', { room: d.room }) : null]
    .filter(Boolean)
    .join(' · ')
const hours = (d: OfflineDoctor) =>
  d.from && d.to ? `${d.from.slice(0, 5)}–${d.to.slice(0, 5)}` : ''

/** Chooses the patient named in the address, as the registration screen sends them here. */
async function preselect() {
  const passed = route.query.patient
  if (passed === undefined) return
  // Taken out of the address, so that a reload does not bring the patient back after the token.
  void router.replace({ query: {} })
  const id = Number(passed)
  if (!Number.isSafeInteger(id) || id <= 0) return
  // What the user has done in the meantime wins over the passed patient.
  const untouched = () => !patient.value && !registering.value
  try {
    const p = await patientsApi.get(id)
    if (!untouched()) return
    const name = [p.firstName, p.lastName].filter(Boolean).join(' ')
    choose({ id: p.id, pid: p.pid, name, patientType: p.patientType })
  } catch (e) {
    if (untouched()) error.value = t(errorKey(e))
  }
}

// The list shown is the server's or this computer's, whichever can be trusted now. A lock keeps what was chosen.
watch(offline, () => {
  searchSeq++
  found.value = null
  doctorId.value = null
  error.value = null
  void loadDoctors()
})
// The computer's own list can be read only once its store is open.
watch(
  () => outbox.allowed.value,
  (allowed) => {
    if (allowed && offline.value) void loadDoctors()
  },
)

onMounted(() => {
  void loadDoctors()
  void preselect()
})
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('walkIn.title') }}</h1>
  <v-alert v-if="offline" type="warning" class="mb-4" data-test="offline">{{
    t(cannotSave ? 'walkIn.offline' : 'walkIn.offlineQueue')
  }}</v-alert>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>

  <v-card v-if="result" class="pa-4" data-test="done">
    <p class="text-h4 mb-2">{{ result.ticket.tokenNo }}</p>
    <p class="mb-1">{{ patient?.name }} ({{ patient?.pid }})</p>
    <p v-if="result.ahead !== null" class="mb-1">
      {{ t('walkIn.ahead', { count: result.ahead }) }}
    </p>
    <p v-else class="mb-3" data-test="queued">{{ t('walkIn.queued') }}</p>
    <p v-if="result.estimatedWaitMinutes !== null" class="mb-3">
      {{ t('walkIn.estimate', { minutes: result.estimatedWaitMinutes }) }}
    </p>
    <div class="d-flex flex-wrap ga-2">
      <v-btn color="primary" data-test="ticket" @click="printing = true">{{
        t('queue.ticket.show')
      }}</v-btn>
      <v-btn v-if="result.ahead !== null" :to="{ name: 'queue' }" variant="outlined">{{
        t('walkIn.openQueue')
      }}</v-btn>
      <v-btn variant="text" data-test="next" @click="next">{{ t('walkIn.next') }}</v-btn>
    </div>
  </v-card>

  <template v-else>
    <v-card class="pa-4 mb-4">
      <h2 class="text-h6 mb-2">{{ t('walkIn.patient') }}</h2>
      <div v-if="patient" class="d-flex flex-wrap align-center ga-3" data-test="chosen">
        <strong>{{ patient.name }}</strong>
        <span>{{ patient.pid }}</span>
        <v-btn size="small" variant="text" data-test="change" :disabled="busy" @click="change">{{
          t('walkIn.change')
        }}</v-btn>
      </div>
      <QuickRegisterForm
        v-else-if="registering"
        :api="quickApi"
        :reference-api="referenceApi"
        :disabled="cannotSave"
        :offline="offline"
        @registered="choose"
        @cancel="registering = false"
      />
      <template v-else>
        <form
          class="d-flex flex-wrap align-start ga-2"
          data-test="search-form"
          @submit.prevent="search"
        >
          <v-text-field
            v-model="query"
            data-test="query"
            :label="t('patients.search')"
            style="min-width: 240px"
          />
          <v-btn type="submit" data-test="find" :disabled="cannotSave">{{
            t('patients.find')
          }}</v-btn>
          <v-btn
            v-if="auth.has('patient.create')"
            variant="outlined"
            :disabled="cannotSave"
            data-test="quick"
            @click="registering = true"
            >{{ t('walkIn.quickRegister') }}</v-btn
          >
        </form>
        <v-alert v-if="found && moreMatches" type="info" class="mb-2" data-test="more">{{
          t('walkIn.moreMatches')
        }}</v-alert>
        <p v-if="found && found.length === 0">{{ t('patients.empty') }}</p>
        <v-list v-else-if="found">
          <v-list-item
            v-for="p in found"
            :key="p.pid"
            :data-test="`patient-${p.id ?? p.pid}`"
            @click="choose(p)"
          >
            {{ p.name }} ({{ p.pid }})
          </v-list-item>
        </v-list>
      </template>
    </v-card>

    <form data-test="visit-form" @submit.prevent="issue">
      <v-card class="pa-4 mb-4">
        <h2 class="text-h6 mb-2">{{ t('walkIn.visit') }}</h2>
        <v-select
          v-model="visitType"
          :items="types"
          :disabled="!patient"
          :label="t('queue.type')"
          data-test="type"
        />
        <v-text-field
          v-if="typeChanged"
          v-model="reason"
          data-test="reason"
          :maxlength="TEXT_MAX"
          :label="t('walkIn.reason')"
        />
        <v-textarea
          v-model="complaint"
          data-test="complaint"
          rows="2"
          :maxlength="TEXT_MAX"
          :label="t('walkIn.complaint')"
        />
      </v-card>

      <v-card class="pa-4 mb-4">
        <h2 class="text-h6 mb-2">{{ t('walkIn.doctor') }}</h2>
        <p v-if="doctors.length === 0">{{ t('walkIn.noDoctors') }}</p>
        <v-radio-group v-model="doctorId" :aria-label="t('walkIn.doctor')">
          <v-radio
            v-for="d in doctors"
            :key="d.doctorId"
            :value="d.doctorId"
            :disabled="!d.onDuty"
            :data-test="`doctor-${d.doctorId}`"
          >
            <template #label>
              <div>
                <strong>{{ doctorLine(d) }}</strong>
                <div v-if="d.onDuty">
                  {{ hours(d) }}
                  <template v-if="d.waiting !== null">
                    · {{ t('walkIn.waiting', { count: d.waiting }) }}
                  </template>
                  <template v-if="d.estimatedWaitMinutes !== null">
                    · {{ t('walkIn.estimate', { minutes: d.estimatedWaitMinutes }) }}
                  </template>
                </div>
                <div v-else>{{ t('walkIn.offDuty') }}</div>
              </div>
            </template>
          </v-radio>
        </v-radio-group>
      </v-card>

      <v-btn
        type="submit"
        color="primary"
        data-test="issue"
        :disabled="!ready || busy || cannotSave"
        >{{ t('walkIn.issue') }}</v-btn
      >
    </form>
  </template>

  <TokenTicket v-if="printing && result" :ticket="result.ticket" @close="printing = false" />
</template>
