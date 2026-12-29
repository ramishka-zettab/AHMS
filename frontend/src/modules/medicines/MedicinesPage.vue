<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, useTemplateRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { isLocaleCode } from '../../core/i18n'
import { formatLkr } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import { createMedicinesApi, type MedicinesApi } from './api'
import MedicineImport from './MedicineImport.vue'
import type { Medicine, MedicineInput } from './types'

const NAME_MAX = 200
const NUMBER = /^\d+(\.\d+)?$/
const FLAGS = ['rxOnly', 'containsMetal', 'visha', 'externalOnly'] as const
const NAMES = ['nameEn', 'nameSi', 'nameTa', 'nameSanskrit'] as const
const UNITS = ['boughtUnit', 'baseUnit', 'dispensedUnit'] as const
const NUMBERS = [
  'boughtFactor',
  'dispensedFactor',
  'costPrice',
  'salePrice',
  'reorderLevel',
] as const

const props = defineProps<{ api?: MedicinesApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createMedicinesApi()
const refApi = props.refApi ?? createReferenceDataApi()
const { t, te, locale } = useI18n()
const online = useOnline()
const auth = useAuthStore()
// The counter has no store-scope level: this key is what acting for it needs.
const canReceive = computed(() => auth.has('inventory.receive'))
const forms = useReferenceList('medicine_form', refApi)
const units = useReferenceList('stock_unit', refApi)

const items = ref<Medicine[]>([])
const page = ref(0)
const pages = ref(1)
const filter = ref('')
/** The medicine being filled in; `item` is null for a new one. */
const open = ref<{ item: Medicine | null } | null>(null)
/** Which of the two files is being imported, if any. */
const importing = ref<'medicines' | 'stock' | null>(null)
const busy = ref(false)
const errors = ref<string[]>([])
const fieldErrors = ref<Record<string, string>>({})

const emptyForm = () => ({
  nameEn: '',
  nameSi: '',
  nameTa: '',
  nameSanskrit: '',
  formCode: '',
  rxOnly: '',
  containsMetal: '',
  visha: '',
  externalOnly: '',
  boughtUnit: '',
  baseUnit: '',
  dispensedUnit: '',
  boughtFactor: '',
  dispensedFactor: '',
  costPrice: '',
  salePrice: '',
  reorderLevel: '',
  active: true,
})
const form = reactive(emptyForm())

/** A list's choices, with the value an edited medicine already has even after it was deactivated. */
function choices(options: { value: string; title: string }[], current?: string) {
  return current && !options.some((o) => o.value === current)
    ? [...options, { value: current, title: current }]
    : options
}
const money = (amount: number) =>
  formatLkr(amount, isLocaleCode(locale.value) ? locale.value : 'en')
const unitName = (code: string) => units.options.value.find((o) => o.value === code)?.title ?? code
const formName = (code: string) => forms.options.value.find((o) => o.value === code)?.title ?? code
const noForms = computed(
  () => !forms.loading.value && !forms.failed.value && !forms.options.value.length,
)

const errorBox = useTemplateRef<{ $el: Element }>('errorBox')

/** Save sits far below the message, so a refusal would otherwise look as if nothing happened. */
async function showErrors(keys: string[]) {
  errors.value = keys
  await nextTick()
  errorBox.value?.$el.scrollIntoView?.({ block: 'center' })
}

function fail(error: unknown) {
  fieldErrors.value = fieldErrorKeys(error, te)
  return showErrors([errorKey(error)])
}

async function load(toPage = page.value) {
  const list = await api.list(filter.value || undefined, toPage)
  items.value = list.items
  page.value = list.page
  pages.value = list.totalPages
}

const show = (toPage: number) => load(toPage).catch(fail)

function start(item: Medicine | null) {
  errors.value = []
  fieldErrors.value = {}
  importing.value = null
  const next = emptyForm()
  if (item) {
    for (const key of NAMES) next[key] = item[key] ?? ''
    for (const key of FLAGS) next[key] = item[key] ? 'YES' : 'NO'
    for (const key of UNITS) next[key] = item[key]
    for (const key of NUMBERS) next[key] = item[key] === null ? '' : String(item[key])
    next.formCode = item.formCode
    next.active = item.active
  }
  Object.assign(form, next)
  open.value = { item }
}

const text = (value: string) => value.trim() || null
const flag = (value: string) => (value === '' ? null : value === 'YES')

function input(item: Medicine | null): MedicineInput {
  return {
    nameEn: form.nameEn.trim(),
    nameSi: text(form.nameSi),
    nameTa: text(form.nameTa),
    nameSanskrit: text(form.nameSanskrit),
    formCode: form.formCode,
    rxOnly: flag(form.rxOnly),
    containsMetal: flag(form.containsMetal),
    visha: flag(form.visha),
    externalOnly: flag(form.externalOnly),
    boughtUnit: form.boughtUnit,
    baseUnit: form.baseUnit,
    dispensedUnit: form.dispensedUnit,
    boughtFactor: text(form.boughtFactor),
    dispensedFactor: text(form.dispensedFactor),
    costPrice: text(form.costPrice),
    salePrice: text(form.salePrice),
    reorderLevel: text(form.reorderLevel),
    active: form.active,
    lockVersion: item?.lockVersion ?? null,
  }
}

async function submit() {
  const current = open.value
  if (!current || busy.value || !online.value) return
  errors.value = []
  // The server cannot say which field a number that is not a number was in.
  fieldErrors.value = Object.fromEntries(
    NUMBERS.filter((key) => form[key].trim() && !NUMBER.test(form[key].trim())).map((key) => [
      key,
      'validation.Digits',
    ]),
  )
  if (Object.keys(fieldErrors.value).length) {
    await showErrors(['error.validation'])
    return
  }
  busy.value = true
  try {
    const body = input(current.item)
    if (current.item) await api.change(current.item.id, body)
    else await api.add(body)
    open.value = null
    await load()
  } catch (error) {
    fail(error)
    if (isConflict(error)) {
      // Saving what was typed over someone else's change would undo it: show the current record instead.
      open.value = null
      await load().catch(() => {})
    }
  } finally {
    busy.value = false
  }
}

function cancel() {
  open.value = null
  errors.value = []
  fieldErrors.value = {}
}

function startImport(kind: 'medicines' | 'stock') {
  open.value = null
  errors.value = []
  importing.value = kind
}

onMounted(() => show(0))
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('medicines.title') }}</h1>
  <p class="mb-4">{{ t('medicines.intro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('medicines.offline')
  }}</v-alert>
  <v-alert v-if="noForms" type="info" class="mb-4" data-test="no-forms">{{
    t('medicines.noForms')
  }}</v-alert>
  <v-alert v-if="errors.length" ref="errorBox" type="error" class="mb-4" data-test="error">
    <p v-for="key in errors" :key="key">{{ t(key) }}</p>
  </v-alert>

  <MedicineImport
    v-if="importing"
    :key="importing"
    :stock="importing === 'stock'"
    :api="api"
    :online="online"
    @imported="show(0)"
    @close="importing = null"
  />

  <v-card v-if="open" class="pa-4 mb-4">
    <form data-test="medicine-form" novalidate @submit.prevent="submit">
      <h2 class="text-h6 mb-2">
        {{ open.item ? `${t('medicines.edit')} · ${open.item.code}` : t('medicines.add') }}
      </h2>
      <div class="medicines-grid">
        <label v-for="key in NAMES" :key="key">
          {{ t(`medicines.field.${key}`) }}
          <input
            v-model="form[key]"
            class="medicines-input"
            :maxlength="NAME_MAX"
            :data-test="key"
          />
          <span v-if="fieldErrors[key]" class="text-error">{{ t(fieldErrors[key]) }}</span>
        </label>
        <label>
          {{ t('medicines.field.formCode') }}
          <select
            v-model="form.formCode"
            class="medicines-input"
            :disabled="open.item?.formLocked"
            data-test="formCode"
          >
            <option value="">{{ t('medicines.choose') }}</option>
            <option
              v-for="o in choices(forms.options.value, open.item?.formCode)"
              :key="o.value"
              :value="o.value"
            >
              {{ o.title }}
            </option>
          </select>
          <span v-if="open.item?.formLocked" class="text-caption">{{
            t('medicines.formLockedHint')
          }}</span>
          <span v-if="fieldErrors.formCode" class="text-error">{{ t(fieldErrors.formCode) }}</span>
        </label>
        <label v-for="key in UNITS" :key="key">
          {{ t(`medicines.field.${key}`) }}
          <select
            v-model="form[key]"
            class="medicines-input"
            :disabled="key === 'baseUnit' && !!open.item"
            :data-test="key"
          >
            <option value="">{{ t('medicines.choose') }}</option>
            <option
              v-for="o in choices(units.options.value, open.item?.[key])"
              :key="o.value"
              :value="o.value"
            >
              {{ o.title }}
            </option>
          </select>
          <span v-if="fieldErrors[key]" class="text-error">{{ t(fieldErrors[key]) }}</span>
        </label>
        <label v-for="key in NUMBERS" :key="key">
          {{ t(`medicines.field.${key}`) }}
          <input v-model="form[key]" class="medicines-input" inputmode="decimal" :data-test="key" />
          <span v-if="fieldErrors[key]" class="text-error">{{ t(fieldErrors[key]) }}</span>
        </label>
        <label v-for="key in FLAGS" :key="key">
          {{ t(`medicines.field.${key}`) }}
          <select v-model="form[key]" class="medicines-input" :data-test="key">
            <option value="">{{ t('medicines.choose') }}</option>
            <option value="YES">{{ t('medicines.yes') }}</option>
            <option value="NO">{{ t('medicines.no') }}</option>
          </select>
          <span v-if="fieldErrors[key]" class="text-error">{{ t(fieldErrors[key]) }}</span>
        </label>
      </div>
      <label v-if="open.item" class="d-block mb-2">
        <input v-model="form.active" type="checkbox" data-test="active" />
        {{ t('medicines.active') }}
      </label>
      <p class="text-caption mb-2">{{ t('medicines.noStockHere') }}</p>
      <div class="d-flex ga-2">
        <v-btn type="submit" color="primary" :loading="busy" :disabled="!online" data-test="save">{{
          t('medicines.save')
        }}</v-btn>
        <v-btn variant="text" :disabled="busy" data-test="cancel" @click="cancel">{{
          t('medicines.cancel')
        }}</v-btn>
      </div>
    </form>
  </v-card>

  <v-card class="pa-4">
    <div class="d-flex flex-wrap ga-4 align-center mb-3">
      <label>
        {{ t('medicines.field.formCode') }}
        <select v-model="filter" class="medicines-filter" data-test="filter-form" @change="show(0)">
          <option value="">{{ t('medicines.all') }}</option>
          <option v-for="o in forms.options.value" :key="o.value" :value="o.value">
            {{ o.title }}
          </option>
        </select>
      </label>
      <v-spacer />
      <v-btn
        variant="outlined"
        :disabled="!online"
        data-test="start-import"
        @click="startImport('medicines')"
        >{{ t('medicines.import.title') }}</v-btn
      >
      <v-btn
        v-if="canReceive"
        variant="outlined"
        :disabled="!online"
        data-test="start-stock"
        @click="startImport('stock')"
        >{{ t('medicines.openingStock.title') }}</v-btn
      >
      <v-btn color="primary" :disabled="!online" data-test="add" @click="start(null)">{{
        t('medicines.add')
      }}</v-btn>
    </div>
    <p v-if="!items.length" data-test="empty">{{ t('medicines.empty') }}</p>
    <v-table v-else density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('medicines.code') }}</th>
          <th scope="col">{{ t('medicines.field.nameEn') }}</th>
          <th scope="col">{{ t('medicines.field.formCode') }}</th>
          <th scope="col">{{ t('medicines.field.dispensedUnit') }}</th>
          <th scope="col">{{ t('medicines.field.costPrice') }}</th>
          <th scope="col">{{ t('medicines.field.salePrice') }}</th>
          <th scope="col">{{ t('medicines.field.reorderLevel') }}</th>
          <th scope="col">{{ t('medicines.status') }}</th>
          <th scope="col"></th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="item in items" :key="item.id" :data-test="`medicine-${item.id}`">
          <td>{{ item.code }}</td>
          <td>{{ item.nameEn }}</td>
          <td>{{ formName(item.formCode) }}</td>
          <td>{{ unitName(item.dispensedUnit) }}</td>
          <td>{{ money(item.costPrice) }}</td>
          <td>{{ money(item.salePrice) }}</td>
          <td>{{ item.reorderLevel }} {{ unitName(item.baseUnit) }}</td>
          <td>{{ t(item.active ? 'medicines.active' : 'medicines.inactive') }}</td>
          <td>
            <v-btn
              variant="text"
              size="small"
              :disabled="!online || busy"
              :data-test="`edit-${item.id}`"
              @click="start(item)"
              >{{ t('medicines.edit') }}</v-btn
            >
          </td>
        </tr>
      </tbody>
    </v-table>
    <div v-if="pages > 1" class="d-flex ga-2 mt-2">
      <v-btn variant="text" :disabled="page === 0" @click="show(page - 1)">{{
        t('medicines.previous')
      }}</v-btn>
      <v-btn
        variant="text"
        :disabled="page >= pages - 1"
        data-test="next"
        @click="show(page + 1)"
        >{{ t('medicines.next') }}</v-btn
      >
    </div>
  </v-card>
</template>

<style scoped>
.medicines-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 8px 16px;
  margin-bottom: 8px;
}
.medicines-input,
.medicines-filter {
  border: 1px solid rgb(var(--v-border-color), 0.4);
  border-radius: 4px;
  padding: 4px 8px;
  background: rgb(var(--v-theme-surface));
  color: inherit;
}
.medicines-input {
  display: block;
  width: 100%;
}
.medicines-filter {
  margin-left: 8px;
}
</style>
