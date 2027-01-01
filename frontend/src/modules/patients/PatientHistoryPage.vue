<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { isLocaleCode } from '../../core/i18n'
import { formatDateTime, formatNumber } from '../../core/i18n/formats'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey } from '../settings/formatError'
import PageButtons from '../stock/PageButtons.vue'
import AllergyChips from './AllergyChips.vue'
import { createPatientsApi, type PatientDetails, type PatientsApi } from './api'
import {
  createHistoryApi,
  HISTORY_TYPES,
  type HistoryApi,
  type HistoryEvent,
  type HistoryPage,
} from './historyApi'
import HistoryTimeline, { type TimelineItem } from './HistoryTimeline.vue'

// View only (hospital Q17): the doctor reads here and writes on paper. There is nothing to type into.
const props = defineProps<{
  id: number
  api?: HistoryApi
  patientsApi?: PatientsApi
  referenceApi?: ReferenceDataApi
}>()
const api = props.api ?? createHistoryApi()
const patients = props.patientsApi ?? createPatientsApi()
const refApi = props.referenceApi ?? createReferenceDataApi()
const { t, te, locale } = useI18n()
const auth = useAuthStore()

const PAGE_SIZE = 20
/** The most the API gives in one page; printing reads page after page. */
const PRINT_PAGE_SIZE = 100

const lists = {
  gender: useReferenceList('gender', refApi),
  referral: useReferenceList('referral_source', refApi),
  allergyType: useReferenceList('allergy_type', refApi),
  severity: useReferenceList('allergy_severity', refApi),
  frequency: useReferenceList('medicine_frequency', refApi),
  when: useReferenceList('medicine_when', refApi),
  unit: useReferenceList('stock_unit', refApi),
}
const fromList = (list: keyof typeof lists, value: string) =>
  lists[list].options.value.find((o) => o.value === value)?.title ?? value

const patient = ref<PatientDetails | null>(null)
const types = ref<string[]>([])
const result = ref<HistoryPage | null>(null)
const printEvents = ref<HistoryEvent[] | null>(null)
const failure = ref('')
const printing = ref(false)
const loading = ref(false)
/** Counts loads; the answer of one that a later one has overtaken is dropped. */
let latest = 0

async function load(page = 0) {
  const mine = ++latest
  printEvents.value = null
  printing.value = false
  loading.value = true
  failure.value = ''
  try {
    const [profile, events] = await Promise.all([
      patients.get(props.id),
      api.history(props.id, types.value, page, PAGE_SIZE),
    ])
    if (mine === latest) {
      patient.value = profile
      result.value = events
      loading.value = false
    }
    return
  } catch (e) {
    if (mine !== latest) return
    result.value = null
    failure.value = errorKey(e)
  }
  if (mine === latest) loading.value = false
}

// A print still being read must not open its dialog over another screen.
onBeforeUnmount(() => {
  latest++
})

/** Every page of the filtered timeline; stops early when a later load has overtaken this one. */
async function allEvents(mine: number) {
  const events: HistoryEvent[] = []
  for (let page = 0, pages = 1; page < pages && mine === latest; page++) {
    const next = await api.history(props.id, types.value, page, PRINT_PAGE_SIZE)
    events.push(...next.items)
    pages = next.totalPages
  }
  return events
}

/** Prints the whole filtered timeline, not only the page on screen. A part of it is never printed. */
async function print() {
  // Printing now would drop the answer the screen is waiting for.
  if (printing.value || loading.value) return
  const mine = ++latest
  printing.value = true
  printEvents.value = null
  failure.value = ''
  try {
    // The allergies are read again too: paper must not carry what was true when the screen was opened.
    const [profile, events] = await Promise.all([patients.get(props.id), allEvents(mine)])
    if (mine !== latest) return
    patient.value = profile
    if (!auth.locked) {
      printEvents.value = events
      await nextTick()
      if (!auth.locked) window.print()
    }
  } catch (e) {
    if (mine === latest) failure.value = errorKey(e)
  }
  if (mine === latest) printing.value = false
}

const code = computed(() => (isLocaleCode(locale.value) ? locale.value : 'en'))
const when = (value: string) => formatDateTime(value, code.value)
const known = (key: string, value: string) => (te(key) ? t(key) : value)

/** What each detail of an event is called and how it reads. Typed text is shown exactly as stored. */
const DETAILS: Record<string, [label: string, value: (v: string) => string]> = {
  quickRegistered: ['history.quickRegistration', () => ''],
  referredByCode: ['registration.field.referredByCode', (v) => fromList('referral', v)],
  substance: ['registration.field.substance', (v) => v],
  allergyTypeCode: ['registration.field.allergyTypeCode', (v) => fromList('allergyType', v)],
  severityCode: ['registration.field.severityCode', (v) => fromList('severity', v)],
  reaction: ['registration.field.reaction', (v) => v],
  state: ['history.status', (v) => known(`history.allergyState.${v}`, v)],
  doctorName: ['history.doctor', (v) => v],
  visitType: ['registration.field.patientType', (v) => known(`registration.patientType.${v}`, v)],
  status: ['history.status', (v) => known(`history.visitStatus.${v}`, v)],
  source: ['history.source', (v) => known(`history.visitSource.${v}`, v)],
  rxNo: ['prescriptions.number', (v) => v],
  prescriptionState: ['history.status', (v) => known(`history.prescriptionState.${v}`, v)],
  errorReason: ['history.errorReason', (v) => v],
}

/** A retired unit still names what a quantity was given in. */
function unitName(unit: string): string {
  const item = lists.unit.items.value.find((u) => u.code === unit)
  return item ? labelFor(item.labels, code.value) : unit
}

/** A prescription's lines arrive as numbered keys: `medicine1`, `dose1`, and so on. */
function medicineLines(details: HistoryEvent['details']): [string, string][] {
  const lines: [string, string][] = []
  for (let n = 1; details[`medicine${n}`] !== undefined; n++) {
    const frequency = details[`frequency${n}`]
    const taken = details[`when${n}`]
    lines.push([
      t('prescriptions.line', { number: n }),
      [
        details[`medicine${n}`],
        details[`dose${n}`],
        frequency && fromList('frequency', frequency),
        taken && fromList('when', taken),
        `${t('prescriptions.days')}: ${details[`days${n}`]}`,
        `${t('prescriptions.qty')}: ${details[`qty${n}`]} ${unitName(details[`unit${n}`] ?? '')}`,
      ]
        .filter(Boolean)
        .join(' · '),
    ])
  }
  return lines
}

function item(event: HistoryEvent): TimelineItem {
  const lines: [string, string][] = []
  for (const [key, [label, value]] of Object.entries(DETAILS)) {
    const raw = event.details[key]
    if (raw === undefined) continue
    // A flag says itself; it is left out when it is off.
    if (key === 'quickRegistered') {
      if (raw === 'true') lines.push([t('history.type.REGISTRATION'), t(label)])
    } else {
      lines.push([t(label), value(raw)])
    }
  }
  lines.push(...medicineLines(event.details))
  return {
    key: `${event.type}-${event.sourceId}`,
    when: when(event.occurredAt),
    type: known(`history.type.${event.type}`, event.type),
    reference: event.reference,
    lines,
  }
}

const items = computed(() => (result.value?.items ?? []).map(item))
const printItems = computed(() => printEvents.value?.map(item) ?? null)
const typeItems = computed(() =>
  HISTORY_TYPES.map((value) => ({ value, title: t(`history.type.${value}`) })),
)
const fullName = computed(() =>
  [patient.value?.firstName, patient.value?.lastName].filter(Boolean).join(' '),
)
const summary = computed(() => {
  const p = patient.value
  if (!p) return ''
  return `${p.pid} · ${fromList('gender', p.sexCode)} · ${t('registration.field.ageYears')}: ${formatNumber(p.age, code.value)}`
})
const filterText = computed(() =>
  types.value.length
    ? types.value.map((type) => t(`history.type.${type}`)).join(', ')
    : t('history.all'),
)
const allergyText = computed(() => {
  const p = patient.value
  if (!p) return ''
  if (p.allergyStatus === 'NONE_KNOWN') return t('patients.allergyNone')
  if (p.allergyStatus === 'NOT_RECORDED') return t('patients.allergyNotRecorded')
  if (!p.allergies.length) return t('patients.allergyNoDetails')
  return p.allergies.map((a) => [a.substance, a.reaction].filter(Boolean).join(': ')).join(', ')
})

function filter(chosen: string[]) {
  types.value = chosen
  void load()
}

// What was prepared for paper does not outlive a lock.
watch(
  () => auth.locked,
  (locked) => {
    if (locked) printEvents.value = null
  },
)

watch(
  () => props.id,
  () => {
    patient.value = null
    result.value = null
    types.value = []
    void load()
  },
  { immediate: true },
)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('history.title') }}</h1>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>

  <template v-if="patient && result">
    <v-card class="pa-4 mb-4" data-test="banner">
      <h2 class="text-h5">{{ fullName }}</h2>
      <p>{{ summary }}</p>
      <div class="d-flex flex-wrap ga-2 mt-2">
        <AllergyChips :status="patient.allergyStatus" :allergies="patient.allergies" />
      </div>
      <v-btn
        class="mt-3"
        variant="text"
        :to="{ name: 'patient-profile', params: { id: patient.id } }"
        >{{ t('history.back') }}</v-btn
      >
    </v-card>

    <div class="d-flex flex-wrap align-center ga-2 mb-2">
      <v-select
        :model-value="types"
        :items="typeItems"
        :label="t('history.filter')"
        multiple
        clearable
        hide-details
        max-width="420"
        @update:model-value="filter($event ?? [])"
      />
      <v-btn :disabled="printing || loading" data-test="print" @click="print">{{
        t('history.print')
      }}</v-btn>
    </div>

    <div data-test="timeline">
      <HistoryTimeline :items="items" />
    </div>
    <PageButtons name="history" :page="result.page" :total-pages="result.totalPages" @go="load" />

    <Teleport to="body">
      <!-- Only on paper. Hidden while locked, so a locked computer prints no patient data. -->
      <div v-if="printItems && !auth.locked" class="history-print">
        <h1>{{ t('history.title') }}</h1>
        <h2>{{ fullName }}</h2>
        <p>{{ summary }}</p>
        <p>{{ t('myQueue.column.allergies') }}: {{ allergyText }}</p>
        <p>{{ t('history.filter') }}: {{ filterText }}</p>
        <p>{{ t('history.printedOn', { date: when(new Date().toISOString()) }) }}</p>
        <HistoryTimeline :items="printItems" />
      </div>
    </Teleport>
  </template>
</template>

<style>
.history-print {
  display: none;
}

@media print {
  body:has(> .history-print) > :not(.history-print) {
    display: none !important;
  }

  .history-print {
    display: block;
    color: #000;
    font-family: 'Noto Sans Sinhala', 'Noto Sans Tamil', system-ui, sans-serif;
  }
}
</style>
