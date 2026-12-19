<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatDate, formatLkr, formatNumber } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'

const { t, locale } = useI18n()
const code = computed(() => locale.value as LocaleCode)
// Sample values show that dates, numbers and LKR follow the chosen language.
const SAMPLE_NUMBER = 1234567
const SAMPLE_AMOUNT = 12500.5
const today = computed(() => formatDate(new Date(), code.value))
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('home.title') }}</h1>
  <p class="mb-6">{{ t('home.subtitle') }}</p>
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
