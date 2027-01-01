<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { formatDate, formatLkr, formatNumber } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import { createMyQueueApi, type MyQueueApi } from '../../modules/queue/myQueueApi'
import type { MyQueueCounts } from '../../modules/queue/types'
import type { Store1Api } from '../../modules/store1/api'
import Store1Dashboard from '../../modules/store1/Store1Dashboard.vue'

const props = defineProps<{ myQueueApi?: MyQueueApi; store1Api?: Store1Api }>()

const { t, te, locale } = useI18n()
const auth = useAuthStore()
const code = computed(() => locale.value as LocaleCode)
// Placeholder per role until the dashboards arrive (AHMS-26): the first role's note, or a generic one.
const roleCode = computed(() => auth.user?.roles[0]?.code ?? '')
const roleNote = computed(() => {
  const key = `home.roles.${roleCode.value}`
  return te(key) ? t(key) : t('home.roles.generic')
})
// Sample values show that dates, numbers and LKR follow the chosen language.
const SAMPLE_NUMBER = 1234567
const SAMPLE_AMOUNT = 12500.5
const today = computed(() => formatDate(new Date(), code.value))

// A doctor's figures for today. Without a connection or a doctor profile there are none to show.
const day = ref<MyQueueCounts | null>(null)
onMounted(async () => {
  if (!auth.has('queue.serve') || !auth.has('patient.view')) return
  try {
    const result = await (props.myQueueApi ?? createMyQueueApi()).counts()
    if (result.doctorId !== null) day.value = result
  } catch {
    day.value = null
  }
})
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('home.welcome', { name: auth.user?.displayName ?? '' }) }}</h1>
  <p class="mb-2">{{ t('home.subtitle') }}</p>
  <v-card variant="tonal" class="role-home mb-6 pa-4" :data-role="roleCode">
    <div class="text-subtitle-1 font-weight-bold">
      {{ auth.user?.roles.map((role) => role.name).join(', ') }}
    </div>
    <div>{{ roleNote }}</div>
  </v-card>
  <v-row v-if="day" class="mb-4">
    <v-col cols="12" sm="6">
      <v-card :to="{ name: 'my-queue' }" class="pa-4" data-test="my-opd">
        <div class="text-subtitle-1">{{ t('home.myOpd') }}</div>
        <div class="text-h4">{{ formatNumber(day.total, code) }}</div>
        <div>{{ t('home.seen', { count: formatNumber(day.seen, code) }) }}</div>
      </v-card>
    </v-col>
    <v-col cols="12" sm="6">
      <v-card :to="{ name: 'my-queue' }" class="pa-4" data-test="waiting-for-me">
        <div class="text-subtitle-1">{{ t('home.waitingForMe') }}</div>
        <div class="text-h4">{{ formatNumber(day.waiting, code) }}</div>
      </v-card>
    </v-col>
  </v-row>
  <!-- The keeper's own store only: a limited grant (Admin, read-only) opens the store screen instead. -->
  <Store1Dashboard v-if="auth.hasFull('store1.view')" :api="props.store1Api" />
  <v-table density="compact" class="home-formats">
    <tbody>
      <tr>
        <th>{{ t('home.today') }}</th>
        <td>{{ today }}</td>
      </tr>
      <tr>
        <th>{{ t('home.number') }}</th>
        <td>{{ formatNumber(SAMPLE_NUMBER, code) }}</td>
      </tr>
      <tr>
        <th>{{ t('home.amount') }}</th>
        <td>{{ formatLkr(SAMPLE_AMOUNT, code) }}</td>
      </tr>
    </tbody>
  </v-table>
</template>
