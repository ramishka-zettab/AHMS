<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import MedicineImport from '../medicines/MedicineImport.vue'
import type { ReferenceDataApi } from '../reference-data/api'
import { errorKey } from '../settings/formatError'
import type { ItemLots, Page } from '../stock/api'
import PageButtons from '../stock/PageButtons.vue'
import { useStockText } from '../stock/useStockText'
import { useOnline } from '../../core/useOnline'
import { createStore1Api, type Store1Api, type Store1Item } from './api'

const props = defineProps<{ api?: Store1Api; refApi?: ReferenceDataApi }>()
const api = props.api ?? createStore1Api()
const { t } = useI18n()
const auth = useAuthStore()
const text = useStockText(props.refApi)
const online = useOnline()

const query = ref('')
/** The term the pages belong to; the box may hold a new one not yet searched. */
const submitted = ref('')
const items = ref<Page<Store1Item> | null>(null)
const detail = ref<ItemLots | null>(null)
const listFailure = ref('')
const detailFailure = ref('')
const importing = ref(false)
/** Count the loads, so an answer for something no longer shown is dropped. */
let listSeq = 0
let detailSeq = 0

const mayImport = computed(() => auth.hasFull('store1.receive'))
const importSource = {
  texts: 'store1.import',
  columns: { required: 'name_en, unit, carton_size, reorder_level', optional: '' },
  check: api.checkImport,
  add: api.importFile,
}

async function load(page = 0) {
  const mine = ++listSeq
  try {
    const result = await api.items(submitted.value, page)
    if (mine !== listSeq) return
    items.value = result
    listFailure.value = ''
  } catch (error) {
    if (mine === listSeq) listFailure.value = errorKey(error)
  }
}

function find() {
  submitted.value = query.value.trim()
  // A batch answer still on its way belongs to the old results.
  detailSeq++
  detail.value = null
  detailFailure.value = ''
  void load()
}

async function open(itemId: number) {
  const mine = ++detailSeq
  detail.value = null
  detailFailure.value = ''
  try {
    const result = await api.lots(itemId)
    if (mine !== detailSeq) return
    detail.value = result
  } catch (error) {
    if (mine === detailSeq) detailFailure.value = errorKey(error)
  }
}

const quantity = (value: number, unit: string) => `${text.number(value)} ${text.unit(unit)}`

onMounted(() => void load())
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('menu.store1') }}</h1>
  <p class="mb-4">{{ t('stock.ledger.typedNote') }}</p>
  <v-alert v-if="listFailure" type="error" class="mb-4" data-test="error">{{
    t(listFailure)
  }}</v-alert>
  <v-alert v-if="detailFailure" type="error" class="mb-4" data-test="batch-error">{{
    t(detailFailure)
  }}</v-alert>

  <v-btn
    v-if="mayImport && !importing"
    color="primary"
    class="mb-4"
    data-test="open-import"
    @click="importing = true"
    >{{ t('store1.import.title') }}</v-btn
  >
  <MedicineImport
    v-if="importing"
    :source="importSource"
    :online="online"
    @imported="load()"
    @close="importing = false"
  />

  <v-card class="pa-4 mb-4">
    <form class="d-flex flex-wrap ga-2" data-test="search-form" @submit.prevent="find">
      <v-text-field
        v-model="query"
        :label="t('stock.ledger.search')"
        hide-details
        maxlength="200"
        data-test="query"
      />
      <v-btn type="submit" color="primary">{{ t('stock.ledger.find') }}</v-btn>
    </form>
    <p v-if="items && !items.items.length" class="mt-2" data-test="no-items">
      {{ t(submitted ? 'store1.noMatch' : 'store1.noItems') }}
    </p>
    <v-table v-if="items && items.items.length" class="mt-3" density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('stock.column.item') }}</th>
          <th scope="col">{{ t('store1.carton') }}</th>
          <th scope="col">{{ t('stock.column.onHand') }}</th>
          <th scope="col">{{ t('stock.column.reorderLevel') }}</th>
          <th scope="col">{{ t('stock.column.note') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="row in items.items"
          :key="row.stock.itemId"
          :data-test="`row-${row.stock.itemId}`"
        >
          <td>
            <v-btn
              variant="text"
              class="text-none"
              :data-test="`item-${row.stock.itemId}`"
              @click="open(row.stock.itemId)"
              >{{ text.name(row.stock) }} ({{ row.stock.code }})</v-btn
            >
          </td>
          <td>
            <template v-if="row.unit && row.cartonSize !== null">{{
              t('store1.perCarton', {
                size: text.number(row.cartonSize),
                unit: text.unit(row.unit),
              })
            }}</template>
          </td>
          <td>{{ quantity(row.stock.onHand, row.stock.baseUnit) }}</td>
          <td>
            <template v-if="row.stock.reorderLevel !== null">{{
              quantity(row.stock.reorderLevel, row.stock.baseUnit)
            }}</template>
          </td>
          <td>
            <v-chip v-if="row.stock.low" color="warning" size="small">{{ t('stock.low') }}</v-chip>
          </td>
        </tr>
      </tbody>
    </v-table>
    <PageButtons
      v-if="items"
      name="items"
      :page="items.page"
      :total-pages="items.totalPages"
      @go="load"
    />
  </v-card>

  <v-card v-if="detail" class="pa-4" data-test="batches">
    <h2 class="text-h6 mb-2">{{ text.name(detail.item) }} · {{ t('stock.ledger.batches') }}</h2>
    <p v-if="!detail.lots.length">{{ t('stock.ledger.noBatches') }}</p>
    <v-table v-else density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('stock.column.batch') }}</th>
          <th scope="col">{{ t('stock.column.expiry') }}</th>
          <th scope="col">{{ t('stock.column.state') }}</th>
          <th scope="col">{{ t('stock.column.onHand') }}</th>
          <th scope="col">{{ t('stock.column.note') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="lot in detail.lots" :key="lot.lotId">
          <td>{{ lot.lotNo }}</td>
          <td>{{ text.date(lot.expiryDate) }}</td>
          <td>{{ t(`stock.lotState.${lot.state}`) }}</td>
          <td>{{ quantity(lot.onHand, detail.item.baseUnit) }}</td>
          <td>
            <v-chip v-if="lot.expired" color="error" size="small">{{ t('stock.expired') }}</v-chip>
            <v-chip v-else-if="lot.expiring" color="warning" size="small">{{
              t('stock.expiring')
            }}</v-chip>
          </td>
        </tr>
      </tbody>
    </v-table>
  </v-card>
</template>
