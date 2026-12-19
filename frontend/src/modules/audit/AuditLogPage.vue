<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatDateTime, formatNumber } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import {
  dayRangeToInstants,
  useAuditApi,
  type AuditChainStatus,
  type AuditEntry,
  type AuditFilters,
} from './auditApi'

const PAGE_SIZE = 20
const EXPORT_FILE_NAME = 'audit-log.csv'

const { t, locale } = useI18n()
const code = computed(() => locale.value as LocaleCode)
const api = useAuditApi()

const userId = ref('')
const q = ref('')
const fromDay = ref('')
const toDay = ref('')
const page = ref(1) // the pager counts from 1, the API from 0
const entries = ref<AuditEntry[]>([])
const totalPages = ref(0)
const loading = ref(false)
const failed = ref(false)
const chain = ref<AuditChainStatus | null>(null)
const chainFailed = ref(false)
const selected = ref<AuditEntry | null>(null)
const detailOpen = ref(false)
const exporting = ref(false)

function currentFilters(): AuditFilters {
  const filters: AuditFilters = { ...dayRangeToInstants(fromDay.value, toDay.value) }
  if (userId.value.trim()) filters.userId = userId.value.trim()
  if (q.value.trim()) filters.q = q.value.trim()
  return filters
}

async function load() {
  loading.value = true
  failed.value = false
  try {
    const result = await api.search(currentFilters(), page.value - 1, PAGE_SIZE)
    entries.value = result.items
    totalPages.value = result.totalPages
  } catch {
    failed.value = true
    entries.value = []
    totalPages.value = 0
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  void load()
}

async function loadChain() {
  chainFailed.value = false
  try {
    chain.value = await api.chainStatus()
  } catch {
    chain.value = null
    chainFailed.value = true
  }
}

function open(entry: AuditEntry) {
  selected.value = entry
  detailOpen.value = true
}

async function exportCsv() {
  exporting.value = true
  failed.value = false
  try {
    const blob = await api.exportCsv(currentFilters())
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = EXPORT_FILE_NAME
    link.click()
    URL.revokeObjectURL(url)
  } catch {
    failed.value = true
  } finally {
    exporting.value = false
  }
}

const when = (at: string) => formatDateTime(at, code.value)
const record = (e: AuditEntry) => (e.entityId ? `${e.entity} ${e.entityId}` : e.entity)

onMounted(() => {
  void load()
  void loadChain()
})
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('audit.title') }}</h1>

  <v-alert
    v-if="chain"
    data-test="chain-status"
    :data-intact="String(chain.intact)"
    :type="chain.intact ? 'success' : 'error'"
    variant="tonal"
    density="compact"
    class="mb-4"
  >
    {{
      chain.intact
        ? t('audit.chainOk', { count: formatNumber(chain.rowsChecked, code) })
        : t('audit.chainBroken', { id: formatNumber(chain.firstBrokenId ?? 0, code) })
    }}
  </v-alert>
  <v-alert v-else-if="chainFailed" type="warning" variant="tonal" density="compact" class="mb-4">
    {{ t('audit.chainUnknown') }}
  </v-alert>

  <form class="d-flex flex-wrap ga-3 align-center mb-4" @submit.prevent="search">
    <v-text-field
      v-model="userId"
      data-test="filter-user"
      :label="t('audit.filterUser')"
      density="compact"
      hide-details
      maxlength="100"
    />
    <v-text-field
      v-model="q"
      data-test="filter-q"
      :label="t('audit.filterSearch')"
      density="compact"
      hide-details
      maxlength="100"
    />
    <v-text-field
      v-model="fromDay"
      data-test="filter-from"
      :label="t('audit.filterFrom')"
      type="date"
      density="compact"
      hide-details
    />
    <v-text-field
      v-model="toDay"
      data-test="filter-to"
      :label="t('audit.filterTo')"
      type="date"
      density="compact"
      hide-details
    />
    <v-btn data-test="audit-search" color="primary" type="submit">{{ t('audit.search') }}</v-btn>
    <v-btn data-test="audit-export" :loading="exporting" @click="exportCsv">
      {{ t('audit.export') }}
    </v-btn>
  </form>

  <v-alert v-if="failed" type="error" variant="tonal" density="compact" class="mb-4">
    {{ t('error.unknown') }}
  </v-alert>

  <v-table density="compact" hover>
    <thead>
      <tr>
        <th>{{ t('audit.colWhen') }}</th>
        <th>{{ t('audit.colUser') }}</th>
        <th>{{ t('audit.colAction') }}</th>
        <th>{{ t('audit.colRecord') }}</th>
        <th>{{ t('audit.colBefore') }}</th>
        <th>{{ t('audit.colAfter') }}</th>
      </tr>
    </thead>
    <tbody>
      <tr
        v-for="entry in entries"
        :key="entry.id"
        data-test="audit-row"
        class="cursor-pointer"
        @click="open(entry)"
      >
        <td>{{ when(entry.at) }}</td>
        <td>{{ entry.userId }}</td>
        <td>{{ entry.action }}</td>
        <td>{{ record(entry) }}</td>
        <td class="text-mono">{{ entry.beforeHash ?? '—' }}</td>
        <td class="text-mono">{{ entry.afterHash ?? '—' }}</td>
      </tr>
      <tr v-if="!loading && !failed && entries.length === 0">
        <td colspan="6">{{ t('audit.empty') }}</td>
      </tr>
    </tbody>
  </v-table>

  <v-pagination
    v-if="totalPages > 1"
    v-model="page"
    :length="totalPages"
    class="mt-4"
    @update:model-value="load"
  />

  <v-dialog v-model="detailOpen" max-width="640">
    <v-card v-if="selected" data-test="audit-detail">
      <v-card-title>{{ selected.action }}</v-card-title>
      <v-card-text>
        <dl>
          <dt>{{ t('audit.colWhen') }}</dt>
          <dd>{{ when(selected.at) }}</dd>
          <dt>{{ t('audit.colUser') }}</dt>
          <dd>{{ selected.userId }}</dd>
          <dt>{{ t('audit.detailDevice') }}</dt>
          <dd>{{ selected.deviceId ?? '—' }}</dd>
          <dt>{{ t('audit.detailAddress') }}</dt>
          <dd>{{ selected.ipAddress ?? '—' }}</dd>
          <dt>{{ t('audit.colRecord') }}</dt>
          <dd>{{ record(selected) }}</dd>
          <dt>{{ t('audit.colBefore') }}</dt>
          <dd class="text-mono">{{ selected.beforeHash ?? '—' }}</dd>
          <dt>{{ t('audit.colAfter') }}</dt>
          <dd class="text-mono">{{ selected.afterHash ?? '—' }}</dd>
          <dt>{{ t('audit.detailDetails') }}</dt>
          <dd class="text-mono">{{ selected.details ?? '—' }}</dd>
        </dl>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn @click="detailOpen = false">{{ t('audit.close') }}</v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>

<style scoped>
.cursor-pointer {
  cursor: pointer;
}
.text-mono {
  font-family: monospace;
}
dt {
  font-weight: 700;
  margin-top: 8px;
}
</style>
