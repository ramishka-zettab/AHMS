<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { formatLkr, formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import type { PriceItem } from '../price-list/api'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import { createTherapiesApi, type TherapiesApi, type Therapy } from './api'
import { draftOf, MINUTES, NAME_MAX, readTherapy, STAFF } from './therapyForm'

const props = defineProps<{ api?: TherapiesApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createTherapiesApi()
const refApi = props.refApi ?? createReferenceDataApi()
const { t, te, locale } = useI18n()
const online = useOnline()
const roomTypes = useReferenceList('therapy_room_type', refApi)
const oils = useReferenceList('therapy_oil', refApi)

const listsFailed = computed(() => roomTypes.failed.value || oils.failed.value)
const reloadLists = () =>
  [roomTypes, oils].filter((list) => list.failed.value).forEach((list) => void list.reload())

const therapies = ref<Therapy[] | null>(null)
const priceItems = ref<PriceItem[] | null>(null)
const failure = ref('')
/** What the last save did, as a message key. */
const done = ref('')
const busy = ref(false)

/** The therapy in the form; `therapy` is null for a new one. */
const editing = ref<{ therapy: Therapy | null } | null>(null)
const draft = ref(draftOf(null))
const errors = ref<Record<string, string>>({})
const formFailure = ref('')

const canSave = computed(() => online.value && !busy.value)
const lang = computed(() => locale.value as LocaleCode)
const errorsFor = (field: string) => (errors.value[field] ? [t(errors.value[field])] : [])

/** A name in the screen's language, or the English one where it has none. */
function name(row: { nameEn: string; nameSi: string | null; nameTa: string | null }): string {
  return { en: row.nameEn, si: row.nameSi, ta: row.nameTa }[lang.value] || row.nameEn
}

interface Choice {
  value: string
  title: string
}
const label = (choices: Choice[], code: string | null) =>
  choices.find((choice) => choice.value === code)?.title ?? code ?? ''

/** A list's choices, with the one the therapy already has even after it was retired. */
function choices(options: Choice[], current: string | null | undefined): Choice[] {
  return current && !options.some((option) => option.value === current)
    ? [...options, { value: current, title: current }]
    : options
}
const roomChoices = computed(() =>
  choices(roomTypes.options.value, editing.value?.therapy?.roomType),
)
const oilChoices = computed(() => choices(oils.options.value, editing.value?.therapy?.defaultOil))
const priceChoices = computed(() =>
  (priceItems.value ?? []).map((item) => ({
    value: item.id,
    title:
      item.price === null ? name(item) : `${name(item)} · ${formatLkr(item.price, lang.value)}`,
  })),
)
const noRoomTypes = computed(
  () => !roomTypes.loading.value && !roomTypes.failed.value && !roomTypes.options.value.length,
)

async function load() {
  try {
    ;[therapies.value, priceItems.value] = await Promise.all([api.list(), api.priceItems()])
    failure.value = ''
  } catch (error) {
    failure.value = errorKey(error)
  }
}

function open(therapy: Therapy | null) {
  editing.value = { therapy }
  draft.value = draftOf(therapy)
  errors.value = {}
  formFailure.value = ''
  done.value = ''
}

async function save() {
  if (!editing.value || !canSave.value) return
  const current = editing.value.therapy
  formFailure.value = ''
  const read = readTherapy(draft.value)
  errors.value = read.errors
  if (!read.therapy) return
  busy.value = true
  try {
    if (current) await api.change(current.id, read.therapy, current.lockVersion)
    else await api.create(read.therapy)
    editing.value = null
    done.value = current ? 'therapies.changed' : 'therapies.added'
    await load()
  } catch (error) {
    errors.value = fieldErrorKeys(error, te)
    const conflict = current ? 'therapies.conflict.change' : 'therapies.conflict.name'
    formFailure.value = isConflict(error) ? conflict : errorKey(error)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('therapies.title') }}</h1>
  <p class="mb-4">{{ t('therapies.intro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('therapies.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <v-alert v-if="done" type="success" class="mb-4" data-test="done">{{ t(done) }}</v-alert>
  <v-alert v-if="listsFailed" type="warning" class="mb-4" data-test="lists-failed">
    {{ t('therapies.listsFailed') }}
    <template #append>
      <v-btn variant="text" data-test="retry-lists" @click="reloadLists">{{
        t('therapies.retry')
      }}</v-btn>
    </template>
  </v-alert>
  <v-alert v-if="noRoomTypes" type="info" class="mb-4" data-test="no-room-types">{{
    t('therapies.noRoomTypes')
  }}</v-alert>
  <v-alert
    v-if="priceItems && !priceItems.length"
    type="info"
    class="mb-4"
    data-test="no-price-items"
    >{{ t('therapies.noPriceItems') }}</v-alert
  >

  <v-card class="pa-4">
    <v-btn color="primary" class="mb-4" :disabled="!online" data-test="add" @click="open(null)">{{
      t('therapies.add')
    }}</v-btn>
    <p v-if="therapies && !therapies.length" data-test="empty">{{ t('therapies.empty') }}</p>
    <v-table v-else-if="therapies" density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('therapies.name') }}</th>
          <th scope="col">{{ t('therapies.minutes') }}</th>
          <th scope="col">{{ t('therapies.roomType') }}</th>
          <th scope="col">{{ t('therapies.staff') }}</th>
          <th scope="col">{{ t('therapies.priceToday') }}</th>
          <th scope="col">{{ t('therapies.oil') }}</th>
          <th scope="col">{{ t('therapies.temperature') }}</th>
          <th scope="col">{{ t('therapies.status') }}</th>
          <th scope="col">{{ t('therapies.actions') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in therapies" :key="row.id" data-test="therapy">
          <td>{{ name(row) }}</td>
          <td>{{ formatNumber(row.durationMinutes, lang) }}</td>
          <td>{{ label(roomTypes.options.value, row.roomType) }}</td>
          <td>{{ formatNumber(row.staffCount, lang) }}</td>
          <td>{{ row.price === null ? t('therapies.noPrice') : formatLkr(row.price, lang) }}</td>
          <td>{{ label(oils.options.value, row.defaultOil) }}</td>
          <td>
            {{
              row.defaultTemperatureC === null ? '' : formatNumber(row.defaultTemperatureC, lang)
            }}
          </td>
          <td>{{ t(row.active ? 'therapies.active' : 'therapies.inactive') }}</td>
          <td>
            <v-btn
              size="small"
              variant="text"
              :aria-label="t('therapies.editName', { name: name(row) })"
              data-test="edit"
              @click="open(row)"
              >{{ t('therapies.edit') }}</v-btn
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
    <v-card v-if="editing" data-test="therapy-dialog">
      <v-card-title class="text-wrap">{{
        editing.therapy
          ? t('therapies.editName', { name: name(editing.therapy) })
          : t('therapies.add')
      }}</v-card-title>
      <form data-test="therapy-form" @submit.prevent="save">
        <v-card-text>
          <v-alert v-if="formFailure" type="error" class="mb-3" data-test="form-error">{{
            t(formFailure)
          }}</v-alert>
          <v-row>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.nameEn"
                :label="t('therapies.nameEn')"
                :maxlength="NAME_MAX"
                :error-messages="errorsFor('nameEn')"
                data-test="name-en"
              />
            </v-col>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.nameSi"
                :label="t('therapies.nameSi')"
                :maxlength="NAME_MAX"
                :error-messages="errorsFor('nameSi')"
                data-test="name-si"
              />
            </v-col>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.nameTa"
                :label="t('therapies.nameTa')"
                :maxlength="NAME_MAX"
                :error-messages="errorsFor('nameTa')"
                data-test="name-ta"
              />
            </v-col>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.durationMinutes"
                :label="t('therapies.minutes')"
                :hint="t('therapies.range', MINUTES)"
                persistent-hint
                inputmode="numeric"
                :error-messages="errorsFor('durationMinutes')"
                data-test="minutes"
              />
            </v-col>
            <v-col cols="12" sm="4">
              <v-select
                v-model="draft.roomType"
                :items="roomChoices"
                :label="t('therapies.roomType')"
                :error-messages="errorsFor('roomType')"
                data-test="room-type"
              />
            </v-col>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.staffCount"
                :label="t('therapies.staff')"
                :hint="t('therapies.range', STAFF)"
                persistent-hint
                inputmode="numeric"
                :error-messages="errorsFor('staffCount')"
                data-test="staff"
              />
            </v-col>
            <v-col cols="12">
              <v-select
                v-model="draft.priceItemId"
                :items="priceChoices"
                :label="t('therapies.priceItem')"
                :hint="t('therapies.priceHint')"
                persistent-hint
                :error-messages="errorsFor('priceItemId')"
                data-test="price-item"
              />
            </v-col>
            <v-col cols="12" sm="6">
              <v-select
                v-model="draft.defaultOil"
                :items="oilChoices"
                :label="t('therapies.oil')"
                clearable
                :error-messages="errorsFor('defaultOil')"
                data-test="oil"
              />
            </v-col>
            <v-col cols="12" sm="6">
              <v-text-field
                v-model="draft.defaultTemperatureC"
                :label="t('therapies.temperature')"
                inputmode="decimal"
                :error-messages="errorsFor('defaultTemperatureC')"
                data-test="temperature"
              />
            </v-col>
            <v-col cols="12">
              <v-checkbox
                v-model="draft.usesHeat"
                :label="t('therapies.usesHeat')"
                :hint="t('therapies.usesHeatHint')"
                persistent-hint
                data-test="uses-heat"
              />
            </v-col>
            <v-col v-if="editing.therapy" cols="12">
              <v-checkbox
                v-model="draft.active"
                :label="t('therapies.activeLabel')"
                hide-details
                data-test="active"
              />
            </v-col>
          </v-row>
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="busy" data-test="close" @click="editing = null">{{
            t('therapies.close')
          }}</v-btn>
          <v-btn type="submit" color="primary" :loading="busy" :disabled="!canSave">{{
            t('therapies.save')
          }}</v-btn>
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>
</template>
