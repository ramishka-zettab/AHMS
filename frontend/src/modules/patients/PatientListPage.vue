<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { ApiRequestError } from '../../core/http/apiError'
import { PATIENT_TYPES } from '../registration/form'
import { createPatientsApi, type PatientsApi, type PatientSummary } from './api'
import { searchTerm } from './searchTerm'

const STATUSES = ['ACTIVE', 'INACTIVE'] as const

const props = defineProps<{ api?: PatientsApi }>()
const api = props.api ?? createPatientsApi()
const { t } = useI18n()
const router = useRouter()

const q = ref(searchTerm.value ?? '')
searchTerm.value = null
const patientType = ref<string | null>(null)
const status = ref<string | null>(null)
const page = ref(0)
const totalPages = ref(0)
const rows = ref<PatientSummary[]>([])
const error = ref<string | null>(null)
/** What the rows on screen were searched with; paging repeats it, whatever is now in the boxes. */
let applied = current()

function current() {
  return { q: q.value.trim(), patientType: patientType.value, status: status.value }
}

/** Counts every load; an answer for an older request is dropped. */
let loadSeq = 0

async function load() {
  const seq = ++loadSeq
  try {
    const result = await api.search({ ...applied, page: page.value })
    if (seq !== loadSeq) return
    rows.value = result.items
    totalPages.value = result.totalPages
    error.value = null
  } catch (e) {
    if (seq !== loadSeq) return
    rows.value = []
    totalPages.value = 0
    const forbidden = e instanceof ApiRequestError && e.status === 403
    error.value = forbidden
      ? t('patients.noAccess')
      : t(e instanceof ApiRequestError ? e.apiError.messageKey : 'error.unknown')
  }
}

function search() {
  applied = current()
  page.value = 0
  void load()
}

function turn(delta: number) {
  page.value += delta
  void load()
}

watch(searchTerm, (value) => {
  if (value === null) return
  searchTerm.value = null
  q.value = value
  search()
})

const open = (id: number) => router.push(`/patients/${id}`)

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('patients.title') }}</h1>
  <v-form class="d-flex flex-wrap ga-2 align-center mb-4" @submit.prevent="search">
    <v-text-field
      v-model="q"
      data-test="patient-q"
      :label="t('patients.search')"
      hide-details
      min-width="260"
    />
    <v-select
      v-model="patientType"
      :items="PATIENT_TYPES.map((v) => ({ value: v, title: t(`registration.patientType.${v}`) }))"
      :label="t('registration.field.patientType')"
      clearable
      hide-details
      max-width="220"
    />
    <v-select
      v-model="status"
      :items="STATUSES.map((v) => ({ value: v, title: t(`patients.status.${v}`) }))"
      :label="t('patients.statusLabel')"
      clearable
      hide-details
      max-width="220"
    />
    <v-btn type="submit" color="primary" data-test="search">{{ t('patients.find') }}</v-btn>
  </v-form>

  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>
  <p v-else-if="rows.length === 0" data-test="empty">{{ t('patients.empty') }}</p>
  <v-table v-if="rows.length" density="compact" class="mb-4">
    <thead>
      <tr>
        <th>{{ t('patients.pid') }}</th>
        <th>{{ t('patients.name') }}</th>
        <th>{{ t('registration.field.ageYears') }}</th>
        <th>{{ t('registration.field.mobile') }}</th>
        <th>{{ t('registration.field.patientType') }}</th>
        <th>{{ t('patients.statusLabel') }}</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="p in rows" :key="p.id" class="cursor-pointer" data-test="row" @click="open(p.id)">
        <td>
          <RouterLink :to="`/patients/${p.id}`" @click.stop>{{ p.pid }}</RouterLink>
        </td>
        <td>{{ p.name }}</td>
        <td>{{ p.age }}</td>
        <td>{{ p.mobile }}</td>
        <td>{{ t(`registration.patientType.${p.patientType}`) }}</td>
        <td>{{ t(`patients.status.${p.status}`) }}</td>
      </tr>
    </tbody>
  </v-table>
  <div v-if="totalPages > 1" class="d-flex ga-2">
    <v-btn :disabled="page === 0" @click="turn(-1)">{{ t('duplicates.previous') }}</v-btn>
    <v-btn :disabled="page + 1 >= totalPages" data-test="next" @click="turn(1)">{{
      t('duplicates.next')
    }}</v-btn>
  </div>
</template>
