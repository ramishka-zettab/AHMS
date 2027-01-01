<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import PageButtons from '../stock/PageButtons.vue'
import {
  createReportsApi,
  RANGES,
  type ReportOutput,
  type ReportRange,
  type ReportRequest,
  type ReportsApi,
  type ReportSummary,
  type ReportView,
} from './api'
import { printBlob } from './print'

const props = defineProps<{ api?: ReportsApi; printer?: (blob: Blob) => void }>()
const api = props.api ?? createReportsApi()
const printer = props.printer ?? printBlob
const { t, te, locale } = useI18n()

const reports = ref<ReportSummary[] | null>(null)
const code = ref('')
const range = ref<ReportRange>('LAST_7_DAYS')
const from = ref('')
const to = ref('')
const view = ref<ReportView | null>(null)
const busy = ref(false)
const failure = ref('')
const fieldFailures = ref<Record<string, string>>({})
/** Counts requests; the answer of one that a later one has overtaken is dropped. */
let latest = 0

const rangeItems = computed(() =>
  RANGES.map((value) => ({ value, title: t(`reports.range.${value}`) })),
)
/** True when the chosen report is of today and takes no period. */
const snapshot = computed(
  () => reports.value?.find((report) => report.code === code.value)?.snapshot === true,
)
const message = (field: string) =>
  fieldFailures.value[field] ? t(fieldFailures.value[field]!) : ''

/** The request the form describes, or null after marking what is missing. */
function request(): ReportRequest | null {
  failure.value = ''
  fieldFailures.value = {}
  const base = { lang: locale.value, range: range.value }
  // A snapshot takes no period, so nothing about one can be missing.
  if (snapshot.value || range.value !== 'CUSTOM') return base
  if (!from.value) fieldFailures.value.from = 'validation.NotNull'
  if (!to.value) fieldFailures.value.to = 'validation.NotNull'
  return from.value && to.value ? { ...base, from: from.value, to: to.value } : null
}

function fail(error: unknown): void {
  failure.value = errorKey(error)
  fieldFailures.value = fieldErrorKeys(error, te)
}

async function show(page = 0): Promise<void> {
  const wanted = request()
  if (!wanted || !code.value) return
  const mine = ++latest
  busy.value = true
  try {
    const result = await api.view(code.value, wanted, page)
    if (mine === latest) view.value = result
  } catch (error) {
    if (mine === latest) {
      view.value = null
      fail(error)
    }
  } finally {
    if (mine === latest) busy.value = false
  }
}

async function exportAs(output: ReportOutput): Promise<void> {
  const wanted = request()
  if (!wanted || !code.value) return
  busy.value = true
  try {
    const blob = await api.exportFile(code.value, output, wanted)
    if (output === 'PRINT') printer(blob)
    else save(blob, `${code.value}.${output.toLowerCase()}`)
  } catch (error) {
    fail(error)
  } finally {
    busy.value = false
  }
}

function save(blob: Blob, name: string): void {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.click()
  URL.revokeObjectURL(url)
}

async function loadList(): Promise<void> {
  try {
    reports.value = await api.list(locale.value)
    code.value ||= reports.value[0]?.code ?? ''
  } catch (error) {
    failure.value = errorKey(error)
  }
}

// A choice that changes what the table would show clears it, so it never sits under the wrong title.
watch([code, range, from, to], () => {
  latest++
  busy.value = false
  view.value = null
})
// Titles, labels and cells come from the server, so a language change asks again.
watch(locale, () => {
  void loadList()
  if (view.value) void show(view.value.rows.page)
})
onMounted(loadList)
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('reports.title') }}</h1>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <p v-if="reports && !reports.length" data-test="no-reports">{{ t('reports.none') }}</p>
  <form v-else-if="reports" data-test="report-form" @submit.prevent="show()">
    <v-row dense>
      <v-col cols="12" sm="6">
        <v-select
          v-model="code"
          :items="reports"
          item-title="title"
          item-value="code"
          :label="t('reports.report')"
        />
      </v-col>
      <v-col v-if="!snapshot" cols="12" sm="6">
        <v-select
          v-model="range"
          data-test="range"
          :items="rangeItems"
          :label="t('reports.period')"
          :error-messages="message('range')"
        />
      </v-col>
      <template v-if="!snapshot && range === 'CUSTOM'">
        <v-col cols="12" sm="6">
          <v-text-field
            v-model="from"
            type="date"
            data-test="from"
            :label="t('reports.from')"
            :error-messages="message('from')"
          />
        </v-col>
        <v-col cols="12" sm="6">
          <v-text-field
            v-model="to"
            type="date"
            data-test="to"
            :label="t('reports.to')"
            :error-messages="message('to')"
          />
        </v-col>
      </template>
    </v-row>
    <div class="d-flex flex-wrap ga-2 mb-4">
      <v-btn type="submit" color="primary" :disabled="busy">{{ t('reports.show') }}</v-btn>
      <v-btn data-test="pdf" :disabled="busy" @click="exportAs('PDF')">{{
        t('reports.downloadPdf')
      }}</v-btn>
      <v-btn data-test="csv" :disabled="busy" @click="exportAs('CSV')">{{
        t('reports.downloadCsv')
      }}</v-btn>
      <v-btn data-test="print" :disabled="busy" @click="exportAs('PRINT')">{{
        t('reports.print')
      }}</v-btn>
    </div>
  </form>

  <v-card v-if="view" class="pa-4">
    <h2 class="text-h6">{{ view.title }}</h2>
    <p class="mb-2" data-test="period">
      {{ snapshot ? t('reports.asOf', { date: view.to }) : `${view.from} – ${view.to}` }}
    </p>
    <p v-if="!view.rows.items.length" data-test="no-rows">{{ t('reports.empty') }}</p>
    <v-table v-else density="compact">
      <thead>
        <tr>
          <th
            v-for="column in view.columns"
            :key="column.key"
            scope="col"
            :class="{ 'text-right': column.numeric }"
          >
            {{ column.label }}
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="(row, index) in view.rows.items" :key="index">
          <td
            v-for="(column, at) in view.columns"
            :key="column.key"
            :class="{ 'text-right': column.numeric }"
          >
            {{ row[at] }}
          </td>
        </tr>
      </tbody>
    </v-table>
    <PageButtons
      name="report"
      :page="view.rows.page"
      :total-pages="view.rows.totalPages"
      @go="show"
    />
  </v-card>
</template>
