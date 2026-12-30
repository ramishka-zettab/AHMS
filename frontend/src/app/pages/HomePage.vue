<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { formatDate, formatLkr, formatNumber } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import { createMyQueueApi, type MyQueueApi } from '../../modules/queue/myQueueApi'
import type { MyQueue } from '../../modules/queue/types'

const props = defineProps<{ myQueueApi?: MyQueueApi }>()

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
const day = ref<MyQueue | null>(null)
const seen = computed(() => day.value?.seen.length ?? 0)
const total = computed(() => {
  const d = day.value
  return d ? (d.current ? 1 : 0) + d.waiting.length + d.toArrive.length + d.seen.length : 0
})
onMounted(async () => {
  if (!auth.has('queue.serve') || !auth.has('patient.view')) return
  try {
    const result = await (props.myQueueApi ?? createMyQueueApi()).mine()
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
        <div class="text-h4">{{ formatNumber(total, code) }}</div>
        <div>{{ t('home.seen', { count: formatNumber(seen, code) }) }}</div>
      </v-card>
    </v-col>
    <v-col cols="12" sm="6">
      <v-card :to="{ name: 'my-queue' }" class="pa-4" data-test="waiting-for-me">
        <div class="text-subtitle-1">{{ t('home.waitingForMe') }}</div>
        <div class="text-h4">{{ formatNumber(day.waiting.length, code) }}</div>
      </v-card>
    </v-col>
  </v-row>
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
