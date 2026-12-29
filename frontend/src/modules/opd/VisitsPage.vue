<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { useAuthStore } from '../../core/auth/authStore'
import { isLocaleCode } from '../../core/i18n'
import { formatDateTime } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { errorKey } from '../settings/formatError'
import { createOpdApi, type OpdApi, type TodayVisits, type VisitRow } from './api'

const props = defineProps<{ api?: OpdApi }>()
const api = props.api ?? createOpdApi()
const { t, locale } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const online = useOnline()

const data = ref<TodayVisits | null>(null)
const error = ref<string | null>(null)
const text = ref<string | null>('')
const type = ref<string | null>(null)
const status = ref<string | null>(null)

const TYPES = ['PAYING', 'NON_PAYING'] as const
const STATUSES = ['WAITING', 'IN_CONSULTATION', 'COMPLETED'] as const
const KPIS = ['visits', 'paying', 'nonPaying', 'notBilled'] as const

const typeOptions = computed(() =>
  TYPES.map((value) => ({ value, title: t(`queue.visitType.${value}`) })),
)
const statusOptions = computed(() =>
  STATUSES.map((value) => ({ value, title: t(`visits.status.${value}`) })),
)

const rows = computed(() => {
  // The clear button sets the field to null.
  const q = (text.value ?? '').trim().toLowerCase()
  return (data.value?.visits ?? []).filter(
    (v) =>
      (!type.value || v.visitType === type.value) &&
      (!status.value || v.status === status.value) &&
      (!q ||
        [v.patientName, v.pid, v.visitNo, v.tokenNo ?? ''].some((value) =>
          value.toLowerCase().includes(q),
        )),
  )
})

async function load() {
  error.value = null
  try {
    data.value = await api.today()
  } catch (e) {
    error.value = t(errorKey(e))
  }
}

const time = (value: string) =>
  formatDateTime(value, isLocaleCode(locale.value) ? locale.value : 'en')
const openPatient = (row: VisitRow) =>
  router.push({ name: 'patient-profile', params: { id: row.patientId } })

onMounted(load)
</script>

<template>
  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <h1 class="text-h4">{{ t('visits.title') }}</h1>
    <v-spacer />
    <v-btn variant="text" data-test="refresh" :disabled="!online" @click="load">{{
      t('visits.refresh')
    }}</v-btn>
    <v-btn :to="{ name: 'queue' }" variant="outlined">{{ t('walkIn.openQueue') }}</v-btn>
  </div>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('visits.offline')
  }}</v-alert>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>

  <template v-if="data">
    <v-row class="mb-2">
      <v-col v-for="kpi in KPIS" :key="kpi" cols="6" sm="3">
        <v-card class="pa-3" :data-test="`kpi-${kpi}`">
          <div class="text-subtitle-2">{{ t(`visits.kpi.${kpi}`) }}</div>
          <div class="text-h4">{{ data.summary[kpi] }}</div>
        </v-card>
      </v-col>
    </v-row>
    <v-row dense>
      <v-col cols="12" sm="6">
        <v-text-field v-model="text" data-test="search" :label="t('visits.search')" clearable />
      </v-col>
      <v-col cols="12" sm="3">
        <v-select v-model="type" :items="typeOptions" :label="t('queue.type')" clearable />
      </v-col>
      <v-col cols="12" sm="3">
        <v-select
          v-model="status"
          :items="statusOptions"
          :label="t('visits.statusLabel')"
          clearable
        />
      </v-col>
    </v-row>
    <p v-if="rows.length === 0" data-test="empty">{{ t('visits.empty') }}</p>
    <v-table v-else density="compact">
      <thead>
        <tr>
          <th
            v-for="column in [
              'visit',
              'arrived',
              'token',
              'patient',
              'doctor',
              'type',
              'status',
              'billing',
            ]"
            :key="column"
            scope="col"
          >
            {{ t(`visits.column.${column}`) }}
          </th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="v in rows" :key="v.visitId" :data-test="`visit-${v.visitId}`">
          <td>{{ v.visitNo }}</td>
          <td>{{ time(v.arrivedAt) }}</td>
          <td>{{ v.tokenNo }}</td>
          <td>
            <v-btn
              v-if="auth.has('patient.view')"
              variant="text"
              size="small"
              class="text-none"
              @click="openPatient(v)"
              >{{ v.patientName }} ({{ v.pid }})</v-btn
            >
            <template v-else>{{ v.patientName }} ({{ v.pid }})</template>
          </td>
          <td>{{ v.doctorName }}</td>
          <td>{{ t(`queue.visitType.${v.visitType}`) }}</td>
          <td>{{ t(`visits.status.${v.status}`) }}</td>
          <td>{{ t(`visits.billing.${v.billing}`) }}</td>
        </tr>
      </tbody>
    </v-table>
  </template>
</template>
