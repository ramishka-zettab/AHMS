<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { useOnline } from '../../core/useOnline'
import type { ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import { createTherapyScheduleApi, type TherapistProfile, type TherapyScheduleApi } from './api'

/** Which accounts are therapists, and their sex for the same-sex rule (AHMS-65). */
const props = defineProps<{ api?: TherapyScheduleApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createTherapyScheduleApi()
const { t, te, locale } = useI18n()
const online = useOnline()
const { items, options } = useReferenceList('gender', props.refApi)

const rows = ref<TherapistProfile[] | null>(null)
const accounts = ref<{ id: number; name: string }[]>([])
/** The one in the form; `row` is null for a new one. */
const open = ref<{ row: TherapistProfile | null } | null>(null)
const form = ref<{ userId: number | null; genderCode: string; active: boolean }>({
  userId: null,
  genderCode: '',
  active: true,
})
const errors = ref<Record<string, string>>({})
const failure = ref('')
const busy = ref(false)

/** Retired items included: a row may still hold one. */
const labelOf = (code: string) => {
  const item = items.value.find((found) => found.code === code)
  return item ? labelFor(item.labels, locale.value as LocaleCode) : code
}
/** The items in use, and the retired one the open row already has. */
const choices = computed(() => {
  const code = open.value?.row?.genderCode
  if (!code || options.value.some((option) => option.value === code)) return options.value
  return [...options.value, { value: code, title: labelOf(code) }]
})
const errorsFor = (field: string) => (errors.value[field] ? [t(errors.value[field])] : [])

async function load() {
  try {
    ;[rows.value, accounts.value] = await Promise.all([api.therapists(), api.accounts()])
  } catch (error) {
    failure.value = errorKey(error)
  }
}

function start(row: TherapistProfile | null) {
  failure.value = ''
  errors.value = {}
  form.value = { userId: null, genderCode: row?.genderCode ?? '', active: row?.active ?? true }
  open.value = { row }
}

async function save() {
  if (!open.value || busy.value || !online.value) return
  const { row } = open.value
  failure.value = ''
  errors.value = {}
  busy.value = true
  try {
    const { userId, ...therapist } = form.value
    if (row) await api.changeTherapist(row.id, therapist, row.version)
    else await api.addTherapist(userId, therapist)
    open.value = null
    await load()
  } catch (error) {
    errors.value = fieldErrorKeys(error, te)
    failure.value = isConflict(error) ? 'therapists.conflict' : errorKey(error)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <h1 class="text-h4">{{ t('therapists.title') }}</h1>
    <v-spacer />
    <v-btn color="primary" :disabled="!online || busy" data-test="add" @click="start(null)">{{
      t('therapists.add')
    }}</v-btn>
  </div>
  <p class="mb-4">{{ t('therapists.intro') }}</p>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>

  <v-card v-if="open" class="pa-4 mb-4" max-width="560">
    <h2 class="text-h6 mb-2">{{ open.row ? open.row.name : t('therapists.add') }}</h2>
    <form data-test="form" @submit.prevent="save">
      <v-select
        v-if="!open.row"
        v-model="form.userId"
        :items="accounts"
        item-title="name"
        item-value="id"
        :label="t('therapists.user')"
        :error-messages="errorsFor('userId')"
        data-test="user"
      />
      <v-select
        v-model="form.genderCode"
        :items="choices"
        :label="t('therapists.gender')"
        :error-messages="errorsFor('genderCode')"
        data-test="gender"
      />
      <v-checkbox v-model="form.active" :label="t('therapists.active')" data-test="active" />
      <v-btn type="submit" color="primary" :loading="busy" :disabled="!online">{{
        t('treatmentPlans.save')
      }}</v-btn>
      <v-btn variant="text" :disabled="busy" data-test="close" @click="open = null">{{
        t('treatmentPlans.close')
      }}</v-btn>
    </form>
  </v-card>

  <p v-if="rows && !rows.length" data-test="empty">{{ t('therapists.empty') }}</p>
  <v-table v-if="rows?.length">
    <thead>
      <tr>
        <th scope="col">{{ t('therapists.name') }}</th>
        <th scope="col">{{ t('therapists.gender') }}</th>
        <th scope="col">{{ t('therapists.status') }}</th>
        <th scope="col"></th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="row in rows" :key="row.id" data-test="row">
        <td>{{ row.name }}</td>
        <td>{{ labelOf(row.genderCode) }}</td>
        <td>{{ t(row.active ? 'therapists.active' : 'therapists.inactive') }}</td>
        <td>
          <v-btn
            variant="text"
            size="small"
            :disabled="!online || busy"
            :aria-label="t('therapists.changeNamed', { name: row.name })"
            data-test="edit"
            @click="start(row)"
            >{{ t('treatmentPlans.change') }}</v-btn
          >
        </td>
      </tr>
    </tbody>
  </v-table>
</template>
