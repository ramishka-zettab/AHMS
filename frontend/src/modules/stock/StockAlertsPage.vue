<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import type { ReferenceDataApi } from '../reference-data/api'
import { errorKey } from '../settings/formatError'
import {
  createStockApi,
  type AlertLot,
  type AlertStatus,
  type Page,
  type StockAlerts,
  type StockApi,
  type StockItem,
} from './api'
import PageButtons from './PageButtons.vue'
import { useStockText } from './useStockText'

const STATUSES: readonly AlertStatus[] = ['EXPIRED', 'EXPIRING']

const props = defineProps<{ api?: StockApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createStockApi()
const { t } = useI18n()
const auth = useAuthStore()
const text = useStockText(props.refApi)

const summary = ref<StockAlerts | null>(null)
const lists = ref<Record<AlertStatus, Page<AlertLot> | null>>({ EXPIRED: null, EXPIRING: null })
const lowStock = ref<Page<StockItem> | null>(null)
const failure = ref('')

const mayAdjust = computed(() => auth.has('inventory.adjust'))
const counts = computed(() => ({
  EXPIRED: summary.value?.expired,
  EXPIRING: summary.value?.expiring,
}))

async function load(status: AlertStatus, page = 0) {
  try {
    lists.value[status] = await api.alertLots(status, page)
  } catch (error) {
    failure.value = errorKey(error)
  }
}

async function loadLow(page = 0) {
  failure.value = ''
  try {
    lowStock.value = await api.items('', page, true)
  } catch (error) {
    failure.value = errorKey(error)
  }
}

onMounted(async () => {
  void loadLow()
  STATUSES.forEach((status) => void load(status))
  try {
    summary.value = await api.alerts()
  } catch (error) {
    failure.value = errorKey(error)
  }
})
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('stock.alerts.title') }}</h1>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <template v-if="summary">
    <p>{{ t('stock.alerts.asOf', { date: text.date(summary.asOf) }) }}</p>
    <p class="mb-4" data-test="warning">
      {{
        summary.warningDays === null
          ? t('stock.alerts.noPeriod')
          : t('stock.alerts.period', { days: text.number(summary.warningDays) })
      }}
    </p>
  </template>

  <v-card class="pa-4 mb-4" data-test="LOW">
    <h2 class="text-h6" data-test="count-low">
      {{ t('stock.alerts.list.LOW') }}
      <template v-if="summary">({{ text.number(summary.lowStock) }})</template>
    </h2>
    <p v-if="lowStock && !lowStock.items.length">{{ t('stock.alerts.none') }}</p>
    <v-table v-else-if="lowStock" density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('stock.column.item') }}</th>
          <th scope="col">{{ t('stock.column.usable') }}</th>
          <th scope="col">{{ t('stock.column.onHand') }}</th>
          <th scope="col">{{ t('stock.column.reorderLevel') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="item in lowStock.items" :key="item.itemId">
          <td>
            <router-link :to="{ name: 'stock-ledger', params: { itemId: item.itemId } }"
              >{{ text.name(item) }} ({{ item.code }})</router-link
            >
          </td>
          <td>{{ text.number(item.usable) }} {{ text.unit(item.baseUnit) }}</td>
          <td>{{ text.number(item.onHand) }} {{ text.unit(item.baseUnit) }}</td>
          <td>{{ text.number(item.reorderLevel!) }} {{ text.unit(item.baseUnit) }}</td>
        </tr>
      </tbody>
    </v-table>
    <PageButtons
      v-if="lowStock"
      name="LOW"
      :page="lowStock.page"
      :total-pages="lowStock.totalPages"
      @go="loadLow"
    />
  </v-card>

  <v-card v-for="status in STATUSES" :key="status" class="pa-4 mb-4" :data-test="status">
    <h2 class="text-h6" :data-test="`count-${status.toLowerCase()}`">
      {{ t(`stock.alerts.list.${status}`) }}
      <template v-if="counts[status] !== undefined">({{ text.number(counts[status]!) }})</template>
    </h2>
    <p v-if="lists[status] && !lists[status]!.items.length">{{ t('stock.alerts.none') }}</p>
    <v-table v-else-if="lists[status]" density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('stock.column.item') }}</th>
          <th scope="col">{{ t('stock.column.batch') }}</th>
          <th scope="col">{{ t('stock.column.expiry') }}</th>
          <th scope="col">{{ t('stock.column.onHand') }}</th>
          <th scope="col">{{ t('stock.column.state') }}</th>
          <th v-if="status === 'EXPIRED' && mayAdjust" scope="col">
            {{ t('stock.column.action') }}
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="lot in lists[status]!.items" :key="lot.lotId">
          <td>
            <router-link :to="{ name: 'stock-ledger', params: { itemId: lot.itemId } }"
              >{{ text.name(lot) }} ({{ lot.code }})</router-link
            >
          </td>
          <td>{{ lot.lotNo }}</td>
          <td>{{ text.date(lot.expiryDate) }}</td>
          <td>{{ text.number(lot.onHand) }} {{ text.unit(lot.baseUnit) }}</td>
          <td>{{ t(`stock.lotState.${lot.state}`) }}</td>
          <td v-if="status === 'EXPIRED' && mayAdjust">
            <v-btn size="small" disabled data-test="write-off">{{
              t('stock.writeOff.action')
            }}</v-btn>
          </td>
        </tr>
      </tbody>
    </v-table>
    <p v-if="status === 'EXPIRED' && mayAdjust && lists.EXPIRED?.items.length" class="mt-2">
      {{ t('stock.writeOff.unavailable') }}
    </p>
    <PageButtons
      v-if="lists[status]"
      :name="status"
      :page="lists[status]!.page"
      :total-pages="lists[status]!.totalPages"
      @go="(page: number) => load(status, page)"
    />
  </v-card>
</template>
