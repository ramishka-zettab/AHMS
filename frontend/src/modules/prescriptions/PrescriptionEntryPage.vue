<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import type { VTextField } from 'vuetify/components'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, unanswered } from '../../core/http/apiError'
import { formatDate } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import { device } from '../../core/offline/device'
import { localStatus } from '../../core/offline/localStatus'
import { listEntries, type EntryHeader } from '../../core/offline/outbox'
import { uploadState } from '../../core/offline/uploader'
import { kickUpload } from '../../core/offline/uploadService'
import { useOfflineAction } from '../../core/offline/useOfflineAction'
import { useOnline } from '../../core/useOnline'
import type { ReferenceDataApi } from '../reference-data/api'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import {
  createPrescriptionsApi,
  type EntryData,
  type PrescriptionRequest,
  type PrescriptionsApi,
  type VisitLookup,
} from './api'
import { blankLine, toRequestLine, validLine } from './lineDraft'
import {
  CHANGE_TYPE,
  nextPrescriptionTempNumber,
  normalisePaperNo,
  storedEntryData,
  storedPatientName,
  waitingPaperNumbers,
} from './offlinePrescription'
import PrescriptionLines from './PrescriptionLines.vue'
import PrescriptionPhoto from './PrescriptionPhoto.vue'
import ReadyList from './ReadyList.vue'

const props = defineProps<{ api?: PrescriptionsApi; referenceApi?: ReferenceDataApi }>()
const api = props.api ?? createPrescriptionsApi()
const { t, te, locale } = useI18n()
const online = useOnline()
const auth = useAuthStore()

const outbox = useOfflineAction<unknown>({
  mode: 'OFFLINE_OK',
  entity: 'prescription',
  type: CHANGE_TYPE,
})
/** An offline session has no server token, whatever the browser says about the network. */
const offline = computed(() => !online.value || auth.offline)
const cannotSave = computed(() => offline.value && !outbox.allowed.value)
/** What is saved is already checked, so the server asks for this too. */
const mayVerify = computed(() => auth.has('prescription.verify'))

/** The list of today's visits is shown only while nothing is chosen. */
const NO_CHOICE: number | null = null
/** As long as the server's patient number. */
const PID_MAX = 60

interface Patient {
  pid: string
  /** Null when this computer does not hold the patient. */
  name: string | null
  /** Null when only the server can find the visit, from the patient, the doctor and the day. */
  visitId: number | null
}
interface Done {
  number: string
  /** The server's id, once the server has it; a photo can be added only then. */
  id?: number
  paperNo: string | null
  /** What became of a prescription saved on this computer; none when the server saved it at once. */
  upload?: Pick<EntryHeader, 'status' | 'held' | 'code'>
  /** Its place in this computer's queue, when it was saved here. */
  entryId?: number
  /** Who it was saved for, whatever the screen holds by the time the save ends. */
  patient: Patient
}

const data = ref<EntryData | null>(null)
const patient = ref<Patient | null>(null)
/** The visits to choose from after a patient was found by number. */
const found = ref<VisitLookup['visits']>([])
const pid = ref('')
const doctorId = ref<number | null>(null)
const paper = ref('')
const noPaper = ref(false)
const lines = ref([blankLine()])
const checked = ref(false)
const done = ref<Done | null>(null)
const busy = ref(false)
const error = ref<string | null>(null)
/** The server's answer about the paper number, or a number still waiting here. */
const paperRefusal = ref<string | null>(null)
/** Paper numbers of this user's prescriptions that have not been uploaded. */
const waitingPapers = ref<string[]>([])
/** Prescriptions given a photo on this screen, from the saved card or the ready list. */
const photographed = ref(new Set<number>())
/** Goes up after each save, so that the ready list is read again. */
const saves = ref(0)
const paperField = ref<VTextField | null>(null)
/** Sent with every try of the same content, so that a retry saves nothing twice. */
let entryKey = crypto.randomUUID()

const paperNo = computed(() => (noPaper.value ? null : normalisePaperNo(paper.value)))
/** Numbers this computer knows are taken. Online, the server's answer is the one that counts. */
const paperTaken = computed(
  () =>
    paperNo.value !== null &&
    (waitingPapers.value.includes(paperNo.value) ||
      (offline.value && !!data.value?.paperNos.includes(paperNo.value))),
)
const paperError = computed(() => {
  if (paperTaken.value) return [t('validation.duplicatePaperNo')]
  if (paperRefusal.value) return [paperRefusal.value]
  if (!noPaper.value && paper.value && !paperNo.value) return [t('prescriptions.badPaperNo')]
  return []
})
const ready = computed(
  () =>
    !!patient.value &&
    doctorId.value !== null &&
    (noPaper.value || (paperNo.value !== null && !paperTaken.value)) &&
    lines.value.every(validLine) &&
    checked.value &&
    mayVerify.value,
)

const doctorName = (id: number) => {
  const doctor = data.value?.doctors.find((d) => d.doctorId === id)
  return doctor ? [doctor.title, doctor.name].filter(Boolean).join(' ') : ''
}
const doctors = computed(() =>
  (data.value?.doctors ?? []).map((d) => ({
    value: d.doctorId,
    title: doctorName(d.doctorId),
  })),
)
const todayVisits = computed(() =>
  (data.value?.visits ?? []).map((v) => ({
    value: v.visitId,
    title: [v.tokenNo, v.patientName, v.pid].filter(Boolean).join(' · '),
  })),
)
const foundVisits = computed(() =>
  found.value.map((v) => ({
    value: v.visitId,
    title: [v.visitNo, formatDate(v.date, locale.value as LocaleCode), doctorName(v.doctorId)]
      .filter(Boolean)
      .join(' · '),
  })),
)

/** Whether a failed call to the server can be answered from this computer instead. */
const canFallBack = (e: unknown) => unanswered(e) && outbox.allowed.value

/** Counts loads; an answer to an older one is dropped. */
let loadSeq = 0
/** What was typed stays: only the lists to choose from are replaced. */
async function load() {
  const seq = ++loadSeq
  try {
    if (outbox.allowed.value) waitingPapers.value = await waitingPaperNumbers()
    let next: EntryData | null
    if (offline.value) next = outbox.allowed.value ? await storedEntryData() : null
    else
      next = await api.entryData().catch(async (e) => {
        // With nothing kept here, the empty lists need the failure said.
        const kept = canFallBack(e) ? await storedEntryData() : null
        if (!kept) throw e
        return kept
      })
    if (seq === loadSeq && next) data.value = next
  } catch (e) {
    if (seq === loadSeq) error.value = t(errorKey(e))
  }
}

/** Counts patient searches and other choices; a search answer overtaken by one of them is dropped. */
let findSeq = 0

function chooseToday(visitId: number | null) {
  const visit = data.value?.visits.find((v) => v.visitId === visitId)
  if (!visit) return
  findSeq++
  found.value = []
  patient.value = { pid: visit.pid, name: visit.patientName, visitId: visit.visitId }
  doctorId.value = visit.doctorId
  error.value = null
}

function chooseVisit(visitId: number | null) {
  const visit = found.value.find((v) => v.visitId === visitId)
  if (!visit) return
  patient.value = { ...patient.value!, visitId: visit.visitId }
  doctorId.value = visit.doctorId
}

function choose(chosen: Omit<Patient, 'visitId'>, visits: VisitLookup['visits']) {
  found.value = visits
  patient.value = { ...chosen, visitId: visits[0]?.visitId ?? null }
  doctorId.value = visits[0]?.doctorId ?? null
}

/** Without the server: today's visits kept here, else the number as typed, for the server to check. */
async function findHere(number: string, seq: number) {
  const visits = (data.value?.visits ?? [])
    .filter((v) => v.pid === number)
    .map((v) => ({ ...v, date: data.value!.date }))
    .reverse()
  const name = visits[0]?.patientName ?? (await storedPatientName(number))
  if (seq === findSeq) choose({ pid: number, name }, visits)
}

async function findPatient() {
  const number = pid.value.trim().toUpperCase()
  if (!number || busy.value) return
  error.value = null
  const seq = ++findSeq
  try {
    if (offline.value) {
      if (outbox.allowed.value) await findHere(number, seq)
      return
    }
    try {
      const answer = await api.lookup(number)
      if (seq !== findSeq) return
      if (!answer.visits.length) error.value = t('prescriptions.noVisit')
      else choose({ pid: answer.pid, name: answer.patientName }, answer.visits)
    } catch (e) {
      if (!canFallBack(e)) throw e
      await findHere(number, seq)
    }
  } catch (e) {
    if (seq !== findSeq) return
    const missing = e instanceof ApiRequestError && e.status === 404
    error.value = t(missing ? 'prescriptions.patientNotFound' : errorKey(e))
  }
}

function change() {
  findSeq++
  patient.value = null
  found.value = []
  doctorId.value = null
  pid.value = ''
}

/** Saves on this computer with its own number, to be uploaded later. */
async function queueForUpload(
  author: string | undefined,
  who: Patient,
  body: Omit<PrescriptionRequest, 'visitId'>,
) {
  if (!device.value || !outbox.allowed.value) return
  const tempNumber = await nextPrescriptionTempNumber(device.value.shortName)
  // Another user may have signed in while this waited; their store must not take this prescription.
  if (auth.user?.id !== author) return
  const saved = await outbox.run({ ...body, visitId: who.visitId, pid: who.pid, tempNumber })
  if (!saved) return
  done.value = {
    number: tempNumber,
    paperNo: body.paperNo,
    upload: { status: 'PENDING' },
    entryId: saved.entryId,
    patient: who,
  }
}

async function save() {
  if (busy.value || !ready.value || cannotSave.value) return
  busy.value = true
  findSeq++
  error.value = null
  paperRefusal.value = null
  // Taken before the first wait: a change of connection or user changes what is on screen.
  const author = auth.user?.id
  const who = patient.value!
  const body = {
    entryKey,
    doctorId: doctorId.value!,
    paperNo: paperNo.value,
    noPaperNumber: noPaper.value,
    checked: checked.value,
    lines: lines.value.map(toRequestLine),
  }
  try {
    if (body.paperNo && outbox.allowed.value) waitingPapers.value = await waitingPaperNumbers()
    // A prescription still waiting to upload holds its number, connection or not.
    if (body.paperNo && waitingPapers.value.includes(body.paperNo)) {
      void showPaperField()
      return
    }
    if (offline.value || who.visitId === null) await queueForUpload(author, who, body)
    else {
      try {
        const saved = await api.enter({ ...body, visitId: who.visitId })
        done.value = { number: saved.rxNo, id: saved.id, paperNo: saved.paperNo, patient: who }
        kickUpload()
      } catch (e) {
        // The same key is sent again, so a reply lost after the server saved adds nothing.
        if (auth.user?.id !== author || !canFallBack(e)) throw e
        await queueForUpload(author, who, body)
      }
    }
    if (done.value) saves.value++
  } catch (e) {
    const refused = fieldErrorKeys(e, te)
    if (refused.paperNo) {
      paperRefusal.value = t(refused.paperNo)
      void showPaperField()
    } else {
      const invalid = e instanceof ApiRequestError && e.status === 400
      error.value = t(invalid ? 'prescriptions.refused' : errorKey(e))
      // The message is at the top, and the button pressed is far below it.
      window.scrollTo({ top: 0 })
    }
  } finally {
    busy.value = false
  }
}

/** The save button is far below the field: without this a refused number looks like nothing happened. */
async function showPaperField() {
  await nextTick()
  paperField.value?.$el.scrollIntoView({ block: 'center' })
  paperField.value?.focus()
}

/** After an upload: the list and the numbers held here have changed. */
async function afterUpload() {
  saves.value++
  try {
    if (outbox.allowed.value) waitingPapers.value = await waitingPaperNumbers()
  } catch {
    // The store closed meanwhile: the numbers read before stay.
  }
}

/** The saved card must say what has become of the entry since: sent, held for approval or refused. */
async function readUpload() {
  const saved = done.value
  if (saved?.upload?.status !== 'PENDING') return
  try {
    const entry = (await listEntries()).find((e) => e.seq === saved.entryId)
    if (entry && done.value === saved)
      saved.upload = { status: entry.status, held: entry.held, code: entry.code }
  } catch {
    // The store closed meanwhile: what is shown stays.
  }
}

const refused = computed(() => done.value?.upload?.status === 'REJECTED')
const waitingToSend = computed(() => done.value?.upload?.status === 'PENDING')
const refusalReason = computed(() => {
  const code = done.value?.upload?.code ?? ''
  if (code === 'PAPER_NUMBER_USED') return t('validation.duplicatePaperNo')
  if (code === 'REFUSED_BY_REVIEW') return t('syncStatus.changeState.REFUSED_BY_REVIEW')
  return t('syncStatus.changeState.REJECTED', { code })
})

function next() {
  done.value = null
  change()
  paper.value = ''
  noPaper.value = false
  lines.value = [blankLine()]
  error.value = null
  void load()
}

watch(
  () => uploadState.lastUploadAt,
  (at) => at && void afterUpload(),
)
// The app shell reads this computer's queue again after every run of the uploader.
watch([done, () => localStatus.entries, () => uploadState.lastUploadAt], readUpload)
// The button pressed is far down a long form: without this the next thing to read can be above the screen.
watch(done, () => window.scrollTo({ top: 0 }), { flush: 'post' })
// "Checked against the paper" holds only for the lines, patient and paper that were checked.
watch(lines, () => (checked.value = false), { deep: true })
watch([() => patient.value?.pid, paper, noPaper], () => (checked.value = false))
watch([paper, noPaper], () => (paperRefusal.value = null))
// Changed content is a new entry.
watch(
  () => JSON.stringify([patient.value, doctorId.value, paper.value, noPaper.value, lines.value]),
  () => (entryKey = crypto.randomUUID()),
)
watch(noPaper, (none) => none && (paper.value = ''))
watch(offline, () => {
  error.value = null
  void load()
})
// The computer's own list can be read only once its store is open.
watch(
  () => outbox.allowed.value,
  (allowed) => allowed && void load(),
)

onMounted(() => {
  kickUpload()
  void load()
})
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('prescriptions.title') }}</h1>
  <v-alert v-if="offline" type="warning" class="mb-4" data-test="offline">{{
    t(cannotSave ? 'prescriptions.offline' : 'prescriptions.offlineQueue')
  }}</v-alert>
  <v-alert v-if="offline && !cannotSave && !data" type="info" class="mb-4">{{
    t('prescriptions.noStored')
  }}</v-alert>
  <v-alert v-if="!mayVerify" type="info" class="mb-4">{{ t('prescriptions.noVerify') }}</v-alert>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>

  <v-card v-if="done" class="pa-4" data-test="done">
    <v-alert v-if="refused" type="error" class="mb-3" data-test="refused">
      <p>{{ t('prescriptions.refusedBySync', { screen: t('menu.sync') }) }}</p>
      <p>{{ refusalReason }}</p>
    </v-alert>
    <h2 v-else class="text-h6 mb-2">{{ t('prescriptions.saved') }}</h2>
    <p class="text-h5 mb-1">{{ done.number }}</p>
    <p v-if="done.paperNo" class="mb-1">
      {{ t('prescriptions.paper', { number: done.paperNo }) }}
    </p>
    <v-alert v-else-if="!refused" type="info" class="mb-3" data-test="write-number">{{
      t('prescriptions.writeNumber', { number: done.number })
    }}</v-alert>
    <p class="mb-1">{{ done.patient.name }} ({{ done.patient.pid }})</p>
    <PrescriptionPhoto
      v-if="done.id !== undefined"
      :id="done.id"
      :key="done.id"
      class="mb-3"
      :api="api"
      :has-photo="photographed.has(done.id)"
      :offline="offline"
      data-test="done-photo"
      @added="(id) => (photographed.add(id), saves++)"
    />
    <p v-else-if="!refused" class="mb-3">
      {{
        t(
          auth.has('pharmacy.dispense')
            ? 'prescriptions.photoLater'
            : 'prescriptions.photoLaterOther',
        )
      }}
    </p>
    <template v-if="waitingToSend">
      <p v-if="done.upload?.held" class="mb-3" data-test="held">{{ t('prescriptions.held') }}</p>
      <p v-else class="mb-3" data-test="queued">{{ t('prescriptions.queued') }}</p>
      <v-alert
        v-if="uploadState.status === 'attention'"
        type="warning"
        class="mb-3"
        data-test="attention"
        >{{ t('syncStatus.needsAttention') }}</v-alert
      >
    </template>
    <v-btn color="primary" data-test="next" @click="next">{{ t('prescriptions.next') }}</v-btn>
  </v-card>

  <template v-else>
    <v-card class="pa-4 mb-4">
      <h2 class="text-h6 mb-2">{{ t('prescriptions.header') }}</h2>
      <div v-if="patient" class="mb-3">
        <div class="d-flex flex-wrap align-center ga-3" data-test="chosen">
          <strong v-if="patient.name">{{ patient.name }}</strong>
          <span>{{ patient.pid }}</span>
          <v-btn size="small" variant="text" data-test="change" :disabled="busy" @click="change">{{
            t('prescriptions.change')
          }}</v-btn>
        </div>
        <v-alert v-if="!patient.name" type="info" class="mt-2">{{
          t('prescriptions.unknownPatient')
        }}</v-alert>
        <v-select
          v-if="found.length"
          class="mt-2"
          :model-value="patient.visitId"
          :items="foundVisits"
          :label="t('prescriptions.visit')"
          data-test="found-visit"
          @update:model-value="chooseVisit"
        />
      </div>
      <template v-else>
        <v-select
          :model-value="NO_CHOICE"
          :items="todayVisits"
          :label="t('prescriptions.todayVisit')"
          :no-data-text="t('prescriptions.noVisits')"
          data-test="visit"
          @update:model-value="chooseToday"
        />
        <form class="d-flex flex-wrap align-start ga-2" @submit.prevent="findPatient">
          <v-text-field
            v-model="pid"
            :maxlength="PID_MAX"
            :label="t('prescriptions.pid')"
            style="min-width: 240px"
            data-test="pid"
          />
          <v-btn type="submit" data-test="find-pid" :disabled="cannotSave">{{
            t('prescriptions.findPid')
          }}</v-btn>
        </form>
      </template>
      <v-row dense>
        <v-col cols="12" sm="6">
          <v-select
            v-model="doctorId"
            :items="doctors"
            :label="t('prescriptions.doctor')"
            data-test="doctor"
          />
        </v-col>
        <v-col cols="12" sm="6">
          <v-text-field
            ref="paperField"
            v-model="paper"
            prefix="P-"
            inputmode="numeric"
            :label="t('prescriptions.paperNo')"
            :hint="t('prescriptions.paperNoHint')"
            :disabled="noPaper"
            :error-messages="paperError"
            data-test="paper"
          />
          <v-checkbox
            v-model="noPaper"
            :label="t('prescriptions.noPaperNumber')"
            hide-details
            data-test="no-paper"
          />
        </v-col>
      </v-row>
    </v-card>

    <form data-test="entry-form" @submit.prevent="save">
      <h2 class="text-h6 mb-2">{{ t('prescriptions.lines') }}</h2>
      <PrescriptionLines
        v-model="lines"
        :medicines="data?.medicines ?? []"
        :reference-api="referenceApi"
      />
      <v-checkbox v-model="checked" :label="t('prescriptions.checked')" data-test="checked" />
      <v-btn
        type="submit"
        color="primary"
        data-test="save"
        :disabled="!ready || busy || cannotSave"
        >{{ t('prescriptions.save') }}</v-btn
      >
    </form>
  </template>

  <ReadyList
    v-if="auth.has('pharmacy.dispense')"
    :api="api"
    :offline="offline"
    :version="saves"
    @photo="(id) => photographed.add(id)"
  />
</template>
