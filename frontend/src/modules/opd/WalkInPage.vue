<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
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
  type DoctorOnDuty,
  type OpdApi,
  type QuickRegisterApi,
  type WalkInResult,
} from './api'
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

interface Chosen {
  id: number
  pid: string
  name: string
  patientType: string
}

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
const doctors = ref<DoctorOnDuty[]>([])
const doctorId = ref<number | null>(null)
const result = ref<WalkInResult | null>(null)
const printing = ref(false)
const busy = ref(false)
const error = ref<string | null>(null)

const typeChanged = computed(() => !!patient.value && visitType.value !== patient.value.patientType)
const ready = computed(
  () =>
    !!patient.value &&
    doctorId.value !== null &&
    (!typeChanged.value || reason.value.trim() !== ''),
)
const types = computed(() =>
  PATIENT_TYPES.map((value) => ({ value, title: t(`queue.visitType.${value}`) })),
)

async function loadDoctors() {
  try {
    doctors.value = await api.doctors()
  } catch (e) {
    error.value = t(errorKey(e))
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
    const page = await patientsApi.search({ q, patientType: null, status: 'ACTIVE', page: 0 })
    if (seq !== searchSeq) return
    found.value = page.items
    moreMatches.value = page.totalItems > page.items.length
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

async function issue() {
  if (busy.value || !ready.value || !online.value) return
  busy.value = true
  error.value = null
  try {
    result.value = await api.walkIn({
      patientId: patient.value!.id,
      doctorId: doctorId.value!,
      visitType: visitType.value!,
      reason: typeChanged.value ? reason.value.trim() : null,
      complaint: complaint.value.trim() || null,
    })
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

const doctorLine = (d: DoctorOnDuty) =>
  [[d.title, d.name].filter(Boolean).join(' '), d.room ? t('queue.room', { room: d.room }) : null]
    .filter(Boolean)
    .join(' · ')
const hours = (d: DoctorOnDuty) =>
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

onMounted(() => {
  void loadDoctors()
  void preselect()
})
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('walkIn.title') }}</h1>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('walkIn.offline')
  }}</v-alert>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>

  <v-card v-if="result" class="pa-4" data-test="done">
    <p class="text-h4 mb-2">{{ result.ticket.tokenNo }}</p>
    <p class="mb-1">{{ patient?.name }} ({{ patient?.pid }})</p>
    <p class="mb-1">{{ t('walkIn.ahead', { count: result.ahead }) }}</p>
    <p v-if="result.estimatedWaitMinutes !== null" class="mb-3">
      {{ t('walkIn.estimate', { minutes: result.estimatedWaitMinutes }) }}
    </p>
    <div class="d-flex flex-wrap ga-2">
      <v-btn color="primary" data-test="ticket" @click="printing = true">{{
        t('queue.ticket.show')
      }}</v-btn>
      <v-btn :to="{ name: 'queue' }" variant="outlined">{{ t('walkIn.openQueue') }}</v-btn>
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
        :disabled="!online"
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
          <v-btn type="submit" data-test="find" :disabled="!online">{{ t('patients.find') }}</v-btn>
          <v-btn
            v-if="auth.has('patient.create')"
            variant="outlined"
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
            :key="p.id"
            :data-test="`patient-${p.id}`"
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
                  {{ hours(d) }} · {{ t('walkIn.waiting', { count: d.waiting }) }}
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
        :disabled="!ready || busy || !online"
        >{{ t('walkIn.issue') }}</v-btn
      >
    </form>
  </template>

  <TokenTicket v-if="printing && result" :ticket="result.ticket" @close="printing = false" />
</template>
