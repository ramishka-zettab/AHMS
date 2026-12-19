<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { formatDate, formatLkr, formatNumber } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'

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
