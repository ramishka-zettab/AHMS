<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { formatDate, formatLkr } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import { useOnline } from '../../core/useOnline'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import {
  CATEGORIES,
  createPriceListApi,
  type PriceCategory,
  type PriceItem,
  type PriceListApi,
} from './api'
import PriceFields from './PriceFields.vue'
import PriceHistoryDialog from './PriceHistoryDialog.vue'
import { emptyPrice, NAME_MAX, readPrice } from './priceFields'

const props = defineProps<{ api?: PriceListApi }>()
const api = props.api ?? createPriceListApi()
const { t, te, locale } = useI18n()
const online = useOnline()
const auth = useAuthStore()

const emptyItem = () => ({
  category: null as PriceCategory | null,
  nameEn: '',
  nameSi: '',
  nameTa: '',
})

const items = ref<PriceItem[] | null>(null)
const filter = ref<PriceCategory | null>(null)
const failure = ref('')
/** What the last change did, as a message key. */
const done = ref('')
const busy = ref(false)

const item = ref(emptyItem())
const first = ref(emptyPrice())
const itemErrors = ref<Record<string, string>>({})

const changing = ref<PriceItem | null>(null)
const change = ref(emptyPrice())
const changeErrors = ref<Record<string, string>>({})
const changeFailure = ref('')

const historyOf = ref<PriceItem | null>(null)

const canSave = computed(() => online.value && !busy.value)
const shown = computed(() =>
  (items.value ?? []).filter((row) => !filter.value || row.category === filter.value),
)
const categories = computed(() =>
  CATEGORIES.map((value) => ({ value, title: t(`priceList.category.${value}`) })),
)

/** The item's name in the screen's language, or the English one where it has none. */
function name(row: PriceItem): string {
  const own = { en: row.nameEn, si: row.nameSi, ta: row.nameTa }[locale.value as LocaleCode]
  return own || row.nameEn
}
const money = (value: number) => formatLkr(value, locale.value as LocaleCode)
const day = (value: string) => formatDate(value, locale.value as LocaleCode)
const errorsFor = (field: string) => (itemErrors.value[field] ? [t(itemErrors.value[field])] : [])
const proposedByMe = (row: PriceItem) => row.pending?.proposedBy === String(auth.user?.id)

/** The server's field errors, with the first price's fields under their own names. */
function serverFields(error: unknown): Record<string, string> {
  return Object.fromEntries(
    Object.entries(fieldErrorKeys(error, te)).map(([field, key]) => [
      field.replace(/^price\./, ''),
      key,
    ]),
  )
}

async function load() {
  try {
    items.value = await api.list()
    failure.value = ''
  } catch (error) {
    failure.value = errorKey(error)
  }
}

async function add() {
  if (!canSave.value) return
  done.value = ''
  failure.value = ''
  const { price, errors } = readPrice(first.value)
  const { category, nameEn, nameSi, nameTa } = item.value
  if (!category) errors.category = 'validation.NotBlank'
  if (!nameEn.trim()) errors.nameEn = 'validation.NotBlank'
  itemErrors.value = errors
  if (!price || !category || !nameEn.trim()) return
  busy.value = true
  try {
    await api.create({
      category,
      nameEn: nameEn.trim(),
      nameSi: nameSi.trim() || null,
      nameTa: nameTa.trim() || null,
      price,
    })
    item.value = emptyItem()
    first.value = emptyPrice()
    done.value = 'priceList.added'
    await load()
  } catch (error) {
    itemErrors.value = serverFields(error)
    failure.value = isConflict(error) ? 'priceList.conflict.name' : errorKey(error)
  } finally {
    busy.value = false
  }
}

function openChange(row: PriceItem) {
  changing.value = row
  change.value = emptyPrice()
  changeErrors.value = {}
  changeFailure.value = ''
}

async function saveChange() {
  const row = changing.value
  if (!row || !canSave.value) return
  done.value = ''
  changeFailure.value = ''
  const { price, errors } = readPrice(change.value)
  changeErrors.value = errors
  if (!price) return
  busy.value = true
  try {
    const saved = await api.propose(row.id, price)
    changing.value = null
    done.value = saved.status === 'PENDING' ? 'priceList.waiting' : 'priceList.changed'
    await load()
  } catch (error) {
    changeErrors.value = serverFields(error)
    changeFailure.value = isConflict(error) ? 'priceList.conflict.pending' : errorKey(error)
  } finally {
    busy.value = false
  }
}

async function decide(row: PriceItem, decision: 'approve' | 'reject') {
  if (!row.pending || !canSave.value) return
  done.value = ''
  failure.value = ''
  busy.value = true
  try {
    await api[decision](row.pending.id)
    done.value = decision === 'approve' ? 'priceList.approved' : 'priceList.rejected'
    await load()
  } catch (error) {
    // Reload first: it clears the message, and shows what the item looks like now.
    await load()
    failure.value = isConflict(error) ? 'priceList.conflict.decide' : errorKey(error)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('priceList.title') }}</h1>
  <p class="mb-4">{{ t('priceList.intro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('priceList.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <v-alert v-if="done" type="success" class="mb-4" data-test="done">{{ t(done) }}</v-alert>

  <v-card class="pa-4 mb-4">
    <h2 class="text-h6 mb-3">{{ t('priceList.addTitle') }}</h2>
    <form data-test="item-form" @submit.prevent="add">
      <v-row>
        <v-col cols="12" sm="3">
          <v-select
            v-model="item.category"
            :items="categories"
            :label="t('priceList.categoryLabel')"
            :error-messages="errorsFor('category')"
            data-test="category"
          />
        </v-col>
        <v-col cols="12" sm="3">
          <v-text-field
            v-model="item.nameEn"
            :label="t('priceList.nameEn')"
            :maxlength="NAME_MAX"
            :error-messages="errorsFor('nameEn')"
            data-test="name-en"
          />
        </v-col>
        <v-col cols="12" sm="3">
          <v-text-field
            v-model="item.nameSi"
            :label="t('priceList.nameSi')"
            :maxlength="NAME_MAX"
            :error-messages="errorsFor('nameSi')"
            data-test="name-si"
          />
        </v-col>
        <v-col cols="12" sm="3">
          <v-text-field
            v-model="item.nameTa"
            :label="t('priceList.nameTa')"
            :maxlength="NAME_MAX"
            :error-messages="errorsFor('nameTa')"
            data-test="name-ta"
          />
        </v-col>
      </v-row>
      <PriceFields v-model="first" :errors="itemErrors" />
      <v-btn type="submit" color="primary" :loading="busy" :disabled="!canSave" data-test="add">{{
        t('priceList.add')
      }}</v-btn>
    </form>
  </v-card>

  <v-card class="pa-4">
    <v-select
      v-model="filter"
      :items="categories"
      :label="t('priceList.filter')"
      clearable
      max-width="360"
      data-test="filter"
    />
    <p v-if="items && !shown.length" data-test="empty">{{ t('priceList.empty') }}</p>
    <v-table v-else-if="shown.length" density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('priceList.name') }}</th>
          <th scope="col">{{ t('priceList.categoryLabel') }}</th>
          <th scope="col">{{ t('priceList.priceToday') }}</th>
          <th scope="col">{{ t('priceList.waitingColumn') }}</th>
          <th scope="col">{{ t('priceList.actions') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in shown" :key="row.id" data-test="item">
          <td>{{ name(row) }}</td>
          <td>{{ t(`priceList.category.${row.category}`) }}</td>
          <td>{{ row.price === null ? t('priceList.notYet') : money(row.price) }}</td>
          <td>
            <template v-if="row.pending">
              <div>
                {{
                  t('priceList.pendingFrom', {
                    amount: money(row.pending.amount),
                    date: day(row.pending.effectiveFrom),
                  })
                }}
              </div>
              <!-- Typed by staff: shown exactly as stored. -->
              <div class="text-caption">
                {{ row.pending.proposedByName }}: {{ row.pending.reason }}
              </div>
              <div class="d-flex flex-wrap ga-2 my-1">
                <v-btn
                  v-if="!proposedByMe(row)"
                  size="small"
                  color="primary"
                  :disabled="!canSave"
                  data-test="approve"
                  @click="decide(row, 'approve')"
                  >{{ t('priceList.approve') }}</v-btn
                >
                <v-btn
                  size="small"
                  variant="outlined"
                  :disabled="!canSave"
                  data-test="reject"
                  @click="decide(row, 'reject')"
                  >{{ t(proposedByMe(row) ? 'priceList.withdraw' : 'priceList.reject') }}</v-btn
                >
              </div>
            </template>
          </td>
          <td>
            <div class="d-flex flex-wrap ga-2">
              <v-btn
                size="small"
                variant="text"
                :disabled="row.pending !== null"
                data-test="change"
                @click="openChange(row)"
                >{{ t('priceList.change') }}</v-btn
              >
              <v-btn size="small" variant="text" data-test="history" @click="historyOf = row">{{
                t('priceList.history')
              }}</v-btn>
            </div>
          </td>
        </tr>
      </tbody>
    </v-table>
  </v-card>

  <!-- It stays open while saving, so the answer has somewhere to show. -->
  <v-dialog
    :model-value="changing !== null"
    max-width="560"
    :persistent="busy"
    @update:model-value="changing = null"
  >
    <v-card v-if="changing" data-test="change-dialog">
      <v-card-title class="text-wrap">{{
        t('priceList.changeTitle', { name: name(changing) })
      }}</v-card-title>
      <form data-test="change-form" @submit.prevent="saveChange">
        <v-card-text>
          <v-alert v-if="changeFailure" type="error" class="mb-3" data-test="change-error">{{
            t(changeFailure)
          }}</v-alert>
          <PriceFields v-model="change" :errors="changeErrors" />
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="busy" data-test="close-change" @click="changing = null">{{
            t('priceList.close')
          }}</v-btn>
          <v-btn type="submit" color="primary" :loading="busy" :disabled="!canSave">{{
            t('priceList.save')
          }}</v-btn>
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>

  <PriceHistoryDialog
    :api="api"
    :item="historyOf"
    :name="historyOf ? name(historyOf) : ''"
    @close="historyOf = null"
  />
</template>
