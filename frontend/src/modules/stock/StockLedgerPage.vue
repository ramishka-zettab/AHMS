<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import type { ReferenceDataApi } from '../reference-data/api'
import { errorKey } from '../settings/formatError'
import {
  createStockApi,
  type ItemLots,
  type LedgerEntry,
  type Page,
  type StockApi,
  type StockItem,
} from './api'
import PageButtons from './PageButtons.vue'
import { useStockText } from './useStockText'

const NOT_FOUND = 404

const props = defineProps<{ itemId?: number; api?: StockApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createStockApi()
const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const text = useStockText(props.refApi)

const query = ref('')
/** The term the picker's pages belong to; the box may hold a new one not yet searched. */
let submitted = ''
const items = ref<Page<StockItem> | null>(null)
const detail = ref<ItemLots | null>(null)
const ledger = ref<Page<LedgerEntry> | null>(null)
const failure = ref('')
const searchFailure = ref('')
/** Counts every load; an answer for an item or page no longer shown is dropped. */
let seq = 0
let searchSeq = 0

const mayAdjust = computed(() => auth.has('inventory.adjust'))
const showWriteOffNote = computed(
  () => mayAdjust.value && !!detail.value?.lots.some((lot) => lot.expired),
)

const failureKey = (error: unknown) =>
  error instanceof ApiRequestError && error.status === NOT_FOUND
    ? 'stock.ledger.notFound'
    : errorKey(error)

async function search(page = 0) {
  const mine = ++searchSeq
  try {
    const result = await api.items(submitted, page)
    if (mine !== searchSeq) return
    items.value = result
    searchFailure.value = ''
  } catch (error) {
    if (mine === searchSeq) searchFailure.value = errorKey(error)
  }
}

function find() {
  submitted = query.value.trim()
  void search()
}

async function loadItem(page = 0) {
  const mine = ++seq
  const id = props.itemId
  failure.value = ''
  if (id === undefined) return
  try {
    const [lots, entries] = await Promise.all([api.lots(id), api.ledger(id, page)])
    if (mine !== seq) return
    detail.value = lots
    ledger.value = entries
  } catch (error) {
    if (mine === seq) failure.value = failureKey(error)
  }
}

const open = (id: number) => router.push({ name: 'stock-ledger', params: { itemId: id } })

/** Shown only when it reads differently: a live posting is entered in the same minute it happens. */
const enteredLater = (entry: LedgerEntry) =>
  text.dateTime(entry.eventAt) !== text.dateTime(entry.enteredAt)

watch(
  () => props.itemId,
  () => {
    detail.value = null
    ledger.value = null
    void loadItem()
  },
)
onMounted(() => {
  void search()
  void loadItem()
})
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('stock.ledger.title') }}</h1>
  <p class="mb-4" data-test="typed-note">{{ t('stock.ledger.typedNote') }}</p>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>

  <v-alert v-if="searchFailure" type="error" class="mb-4" data-test="search-error">{{
    t(searchFailure)
  }}</v-alert>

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
      {{ t('stock.ledger.noItems') }}
    </p>
    <div v-if="items" class="d-flex flex-wrap ga-2 mt-3">
      <v-btn
        v-for="row in items.items"
        :key="row.itemId"
        :variant="row.itemId === itemId ? 'flat' : 'outlined'"
        size="small"
        :data-test="`item-${row.itemId}`"
        @click="open(row.itemId)"
        >{{ text.name(row) }} ({{ row.code
        }}<template v-if="row.low">, {{ t('stock.low') }}</template
        >)</v-btn
      >
    </div>
    <PageButtons
      v-if="items"
      name="items"
      :page="items.page"
      :total-pages="items.totalPages"
      @go="search"
    />
  </v-card>

  <template v-if="itemId !== undefined && detail">
    <v-card class="pa-4 mb-4">
      <h2 class="text-h5">{{ text.name(detail.item) }} ({{ detail.item.code }})</h2>
      <p>
        {{
          t('stock.ledger.totals', {
            onHand: text.number(detail.item.onHand),
            usable: text.number(detail.item.usable),
            unit: text.unit(detail.item.baseUnit),
          })
        }}
      </p>
      <p v-if="detail.item.reorderLevel !== null" data-test="reorder">
        {{ t('stock.column.reorderLevel') }}: {{ text.number(detail.item.reorderLevel) }}
        {{ text.unit(detail.item.baseUnit) }}
        <strong v-if="detail.item.low">{{ t('stock.low') }}</strong>
      </p>

      <h3 class="text-h6 mt-3">{{ t('stock.ledger.batches') }}</h3>
      <p v-if="!detail.lots.length">{{ t('stock.ledger.noBatches') }}</p>
      <v-table v-else density="compact">
        <thead>
          <tr>
            <th scope="col">{{ t('stock.column.batch') }}</th>
            <th scope="col">{{ t('stock.column.expiry') }}</th>
            <th scope="col">{{ t('stock.column.onHand') }}</th>
            <th scope="col">{{ t('stock.column.state') }}</th>
            <th scope="col">{{ t('stock.column.note') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="lot in detail.lots" :key="lot.lotId" :data-test="`lot-${lot.lotId}`">
            <td>{{ lot.lotNo }}</td>
            <td>{{ text.date(lot.expiryDate) }}</td>
            <td>{{ text.number(lot.onHand) }}</td>
            <td>{{ t(`stock.lotState.${lot.state}`) }}</td>
            <td>
              <template v-if="lot.expired">
                {{ t('stock.expired') }}
                <v-btn v-if="mayAdjust" size="small" disabled data-test="write-off">{{
                  t('stock.writeOff.action')
                }}</v-btn>
              </template>
              <template v-else-if="lot.expiring">{{ t('stock.expiring') }}</template>
            </td>
          </tr>
        </tbody>
      </v-table>
      <p v-if="showWriteOffNote" class="mt-2" data-test="write-off-note">
        {{ t('stock.writeOff.unavailable') }}
      </p>
    </v-card>

    <v-card v-if="ledger" class="pa-4">
      <h3 class="text-h6">{{ t('stock.ledger.movements') }}</h3>
      <v-table density="compact">
        <thead>
          <tr>
            <th scope="col">{{ t('stock.column.when') }}</th>
            <th scope="col">{{ t('stock.column.movement') }}</th>
            <th scope="col">{{ t('stock.column.batch') }}</th>
            <th scope="col">{{ t('stock.column.expiry') }}</th>
            <th scope="col">{{ t('stock.column.quantity') }}</th>
            <th scope="col">{{ t('stock.column.balance') }}</th>
            <th scope="col">{{ t('stock.column.reference') }}</th>
            <th scope="col">{{ t('stock.column.by') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="entry in ledger.items" :key="entry.id" :data-test="`entry-${entry.id}`">
            <td>
              {{ text.dateTime(entry.eventAt) }}
              <div v-if="enteredLater(entry)" class="text-caption" data-test="entered">
                {{ t('stock.ledger.entered', { time: text.dateTime(entry.enteredAt) }) }}
              </div>
            </td>
            <td>
              {{ t(`stock.movement.${entry.type}`) }}
              <div v-if="entry.reversesId !== null" class="text-caption">
                {{ t('stock.ledger.correction') }}
              </div>
            </td>
            <td>{{ entry.lotNo }}</td>
            <td>{{ text.date(entry.expiryDate) }}</td>
            <td>{{ text.number(entry.qty) }}</td>
            <td>{{ text.number(entry.balance) }}</td>
            <!-- Document codes as stored, never translated. -->
            <td>{{ entry.refType }} {{ entry.refId }}</td>
            <!-- A person's name, shown as stored. -->
            <td>{{ entry.by }}</td>
          </tr>
        </tbody>
      </v-table>
      <PageButtons
        name="ledger"
        :page="ledger.page"
        :total-pages="ledger.totalPages"
        @go="loadItem"
      />
    </v-card>
  </template>
</template>
