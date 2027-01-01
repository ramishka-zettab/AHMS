<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { formatLkr, formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import type { PriceItem } from '../price-list/api'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import { createPackageCatalogueApi, type PackageCatalogueApi, type TreatmentPackage } from './api'
import { DAYS, draftOf, NAME_MAX, nameIn, readPackage, SESSIONS } from './packageForm'

/** The packages the hospital sells (AHMS-53). */
const props = defineProps<{ api?: PackageCatalogueApi }>()
const api = props.api ?? createPackageCatalogueApi()
const { t, te, locale } = useI18n()
const online = useOnline()

const packages = ref<TreatmentPackage[] | null>(null)
const priceItems = ref<PriceItem[] | null>(null)
const failure = ref('')
/** What the last save did, as a message key. */
const done = ref('')
const busy = ref(false)

/** The package in the form; `row` is null for a new one. */
const editing = ref<{ row: TreatmentPackage | null } | null>(null)
const draft = ref(draftOf(null))
const errors = ref<Record<string, string>>({})
const formFailure = ref('')

const canSave = computed(() => online.value && !busy.value)
const lang = computed(() => locale.value as LocaleCode)
const errorsFor = (field: string) => (errors.value[field] ? [t(errors.value[field])] : [])
const name = (row: Parameters<typeof nameIn>[1]) => nameIn(lang.value, row)
const priceChoices = computed(() =>
  (priceItems.value ?? []).map((item) => ({
    value: item.id,
    title:
      item.price === null ? name(item) : `${name(item)} · ${formatLkr(item.price, lang.value)}`,
  })),
)

async function load() {
  try {
    ;[packages.value, priceItems.value] = await Promise.all([api.list(), api.priceItems()])
    failure.value = ''
  } catch (error) {
    failure.value = errorKey(error)
  }
}

function open(row: TreatmentPackage | null) {
  editing.value = { row }
  draft.value = draftOf(row)
  errors.value = {}
  formFailure.value = ''
  done.value = ''
}

async function save() {
  if (!editing.value || !canSave.value) return
  const current = editing.value.row
  formFailure.value = ''
  const read = readPackage(draft.value)
  errors.value = read.errors
  if (!read.input) return
  busy.value = true
  try {
    if (current) await api.change(current.id, read.input, current.lockVersion)
    else await api.create(read.input)
    editing.value = null
    done.value = current ? 'packageCatalogue.changed' : 'packageCatalogue.added'
    await load()
  } catch (error) {
    errors.value = fieldErrorKeys(error, te)
    const conflict = current ? 'packageCatalogue.conflict.change' : 'packageCatalogue.conflict.name'
    formFailure.value = isConflict(error) ? conflict : errorKey(error)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('packageCatalogue.title') }}</h1>
  <p class="mb-4">{{ t('packageCatalogue.intro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('packageCatalogue.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <v-alert v-if="done" type="success" class="mb-4" data-test="done">{{ t(done) }}</v-alert>
  <v-alert
    v-if="priceItems && !priceItems.length"
    type="info"
    class="mb-4"
    data-test="no-price-items"
    >{{ t('packageCatalogue.noPriceItems') }}</v-alert
  >

  <v-card class="pa-4">
    <v-btn color="primary" class="mb-4" :disabled="!online" data-test="add" @click="open(null)">{{
      t('packageCatalogue.add')
    }}</v-btn>
    <p v-if="packages && !packages.length" data-test="empty">{{ t('packageCatalogue.empty') }}</p>
    <v-table v-else-if="packages" density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('packageCatalogue.name') }}</th>
          <th scope="col">{{ t('packageCatalogue.days') }}</th>
          <th scope="col">{{ t('packageCatalogue.sessions') }}</th>
          <th scope="col">{{ t('packageCatalogue.priceToday') }}</th>
          <th scope="col">{{ t('packageCatalogue.status') }}</th>
          <th scope="col">{{ t('packageCatalogue.actions') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in packages" :key="row.id" data-test="package">
          <td>{{ name(row) }}</td>
          <td>{{ formatNumber(row.days, lang) }}</td>
          <td>{{ formatNumber(row.sessions, lang) }}</td>
          <td>
            {{ row.price === null ? t('packageCatalogue.noPrice') : formatLkr(row.price, lang) }}
          </td>
          <td>{{ t(row.active ? 'packageCatalogue.active' : 'packageCatalogue.inactive') }}</td>
          <td>
            <v-btn
              size="small"
              variant="text"
              :aria-label="t('packageCatalogue.editName', { name: name(row) })"
              data-test="edit"
              @click="open(row)"
              >{{ t('packageCatalogue.edit') }}</v-btn
            >
          </td>
        </tr>
      </tbody>
    </v-table>
  </v-card>

  <!-- It stays open while saving, so the answer has somewhere to show. -->
  <v-dialog
    :model-value="editing !== null"
    max-width="760"
    :persistent="busy"
    @update:model-value="editing = null"
  >
    <v-card v-if="editing" data-test="package-dialog">
      <v-card-title class="text-wrap">{{
        editing.row
          ? t('packageCatalogue.editName', { name: name(editing.row) })
          : t('packageCatalogue.add')
      }}</v-card-title>
      <form data-test="package-form" @submit.prevent="save">
        <v-card-text>
          <v-alert v-if="formFailure" type="error" class="mb-3" data-test="form-error">{{
            t(formFailure)
          }}</v-alert>
          <v-row>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.nameEn"
                :label="t('packageCatalogue.nameEn')"
                :maxlength="NAME_MAX"
                :error-messages="errorsFor('nameEn')"
                data-test="name-en"
              />
            </v-col>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.nameSi"
                :label="t('packageCatalogue.nameSi')"
                :maxlength="NAME_MAX"
                :error-messages="errorsFor('nameSi')"
                data-test="name-si"
              />
            </v-col>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.nameTa"
                :label="t('packageCatalogue.nameTa')"
                :maxlength="NAME_MAX"
                :error-messages="errorsFor('nameTa')"
                data-test="name-ta"
              />
            </v-col>
            <v-col cols="12" sm="6">
              <v-text-field
                v-model="draft.days"
                :label="t('packageCatalogue.days')"
                :hint="t('packageCatalogue.range', DAYS)"
                persistent-hint
                inputmode="numeric"
                :error-messages="errorsFor('days')"
                data-test="days"
              />
            </v-col>
            <v-col cols="12" sm="6">
              <v-text-field
                v-model="draft.sessions"
                :label="t('packageCatalogue.sessions')"
                :hint="t('packageCatalogue.range', SESSIONS)"
                persistent-hint
                inputmode="numeric"
                :error-messages="errorsFor('sessions')"
                data-test="sessions"
              />
            </v-col>
            <v-col cols="12">
              <v-select
                v-model="draft.priceItemId"
                :items="priceChoices"
                :label="t('packageCatalogue.priceItem')"
                :hint="t('packageCatalogue.priceHint')"
                persistent-hint
                :error-messages="errorsFor('priceItemId')"
                data-test="price-item"
              />
            </v-col>
            <v-col v-if="editing.row" cols="12">
              <v-checkbox
                v-model="draft.active"
                :label="t('packageCatalogue.activeLabel')"
                hide-details
                data-test="active"
              />
            </v-col>
          </v-row>
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="busy" data-test="close" @click="editing = null">{{
            t('packageCatalogue.close')
          }}</v-btn>
          <v-btn type="submit" color="primary" :loading="busy" :disabled="!canSave">{{
            t('packageCatalogue.save')
          }}</v-btn>
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>
</template>
