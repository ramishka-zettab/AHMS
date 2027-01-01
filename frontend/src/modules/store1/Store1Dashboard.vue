<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useOnline } from '../../core/useOnline'
import type { ReferenceDataApi } from '../reference-data/api'
import { errorKey } from '../settings/formatError'
import { useStockText } from '../stock/useStockText'
import { createStore1Api, type Store1Api, type Store1Dashboard } from './api'

const props = defineProps<{ api?: Store1Api; refApi?: ReferenceDataApi }>()
const api = props.api ?? createStore1Api()
const { t } = useI18n()
const text = useStockText(props.refApi)
const online = useOnline()

const data = ref<Store1Dashboard | null>(null)
const failure = ref('')

const quantity = (value: number, unit: string) => `${text.number(value)} ${text.unit(unit)}`

const figures = computed(() => {
  const d = data.value
  if (!d) return []
  const expiring =
    d.warningDays === null
      ? t('store1.dashboard.expiringNoLimit')
      : t('store1.dashboard.expiring', { days: text.number(d.warningDays) })
  return [
    { key: 'items', label: t('store1.dashboard.items'), value: d.items, to: 'store1' },
    // No link: the lists below are where these are shown; the items page cannot filter to them.
    { key: 'low', label: t('store1.dashboard.belowReorder'), value: d.belowReorder, to: null },
    { key: 'expiring', label: expiring, value: d.expiring, to: null },
    ...(d.requestsToIssue === null
      ? []
      : [
          {
            key: 'requests',
            label: t('store1.dashboard.toIssue'),
            value: d.requestsToIssue,
            to: 'store1-requests',
          },
        ]),
  ]
})

onMounted(async () => {
  try {
    data.value = await api.dashboard()
  } catch (error) {
    failure.value = errorKey(error)
  }
})
</script>

<template>
  <section class="mb-6" data-test="store1-dashboard">
    <h2 class="text-h5 mb-3">{{ t('menu.store1') }}</h2>
    <v-alert v-if="!online" type="warning" class="mb-3" data-test="offline">{{
      t('store1.dashboard.offline')
    }}</v-alert>
    <v-alert v-if="failure && online" type="error" class="mb-3" data-test="dashboard-error">{{
      t(failure)
    }}</v-alert>
    <template v-if="data">
      <v-row dense class="mb-2">
        <v-col v-for="figure in figures" :key="figure.key" cols="12" sm="6" md="3">
          <v-card
            :to="figure.to ? { name: figure.to } : undefined"
            class="pa-3"
            :data-test="`figure-${figure.key}`"
          >
            <div class="text-subtitle-2">{{ figure.label }}</div>
            <div class="text-h4">{{ text.number(figure.value) }}</div>
          </v-card>
        </v-col>
      </v-row>
      <v-row dense>
        <v-col v-if="data.requestsToIssue !== null" cols="12" md="6">
          <v-card class="pa-3" data-test="requests">
            <h3 class="text-subtitle-1 font-weight-bold mb-1">
              {{ t('store1.dashboard.requests') }}
            </h3>
            <p v-if="!data.requests.length">{{ t('store1.requests.none') }}</p>
            <ul v-else class="pl-4">
              <li v-for="request in data.requests" :key="request.id">
                <router-link :to="{ name: 'store1-requests' }">{{
                  request.transferNo
                }}</router-link>:
                {{
                  request.lines
                    .map((l) => `${l.itemName} ${quantity(l.qtyRequested, l.baseUnitCode)}`)
                    .join(', ')
                }}
              </li>
            </ul>
          </v-card>
        </v-col>
        <v-col cols="12" md="6">
          <v-card class="pa-3" data-test="expiring-list">
            <h3 class="text-subtitle-1 font-weight-bold mb-1">
              {{ t('store1.dashboard.expiringList') }}
            </h3>
            <p v-if="!data.expiringBatches.length">{{ t('store1.dashboard.noExpiring') }}</p>
            <v-table v-else density="compact">
              <thead>
                <tr>
                  <th scope="col">{{ t('stock.column.item') }}</th>
                  <th scope="col">{{ t('stock.column.batch') }}</th>
                  <th scope="col">{{ t('stock.column.expiry') }}</th>
                  <th scope="col">{{ t('stock.column.onHand') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="lot in data.expiringBatches" :key="lot.lotId">
                  <td>{{ text.name(lot) }}</td>
                  <td>{{ lot.lotNo }}</td>
                  <td>{{ text.date(lot.expiryDate) }}</td>
                  <td>{{ quantity(lot.onHand, lot.baseUnit) }}</td>
                </tr>
              </tbody>
            </v-table>
          </v-card>
        </v-col>
        <v-col cols="12" md="6">
          <v-card class="pa-3" data-test="low-list">
            <h3 class="text-subtitle-1 font-weight-bold mb-1">
              {{ t('store1.dashboard.lowList') }}
            </h3>
            <p v-if="!data.lowStock.length">{{ t('store1.dashboard.noLow') }}</p>
            <v-table v-else density="compact">
              <thead>
                <tr>
                  <th scope="col">{{ t('stock.column.item') }}</th>
                  <th scope="col">{{ t('stock.column.usable') }}</th>
                  <th scope="col">{{ t('stock.column.reorderLevel') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in data.lowStock" :key="item.itemId">
                  <td>{{ text.name(item) }}</td>
                  <td>{{ quantity(item.usable, item.baseUnit) }}</td>
                  <td>
                    <template v-if="item.reorderLevel !== null">{{
                      quantity(item.reorderLevel, item.baseUnit)
                    }}</template>
                  </td>
                </tr>
              </tbody>
            </v-table>
          </v-card>
        </v-col>
      </v-row>
    </template>
  </section>
</template>
