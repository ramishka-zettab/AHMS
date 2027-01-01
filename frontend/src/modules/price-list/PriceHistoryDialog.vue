<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatDate, formatDateTime, formatLkr } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import { errorKey } from '../settings/formatError'
import type { PriceItem, PriceListApi, PriceVersion } from './api'

const props = defineProps<{ api: PriceListApi; item: PriceItem | null; name: string }>()
const emit = defineEmits<{ close: [] }>()
const { t, locale } = useI18n()

const rows = ref<PriceVersion[] | null>(null)
const failure = ref('')
const money = (value: number) => formatLkr(value, locale.value as LocaleCode)
const day = (value: string) => formatDate(value, locale.value as LocaleCode)
const when = (value: string) => formatDateTime(value, locale.value as LocaleCode)
/** The server records a withdrawal as the proposer rejecting their own price. */
const outcome = (row: PriceVersion) =>
  row.status === 'REJECTED' && row.decidedBy === row.proposedBy ? 'WITHDRAWN' : row.status

watch(
  () => props.item,
  async (item) => {
    rows.value = null
    failure.value = ''
    if (!item) return
    try {
      const answer = await props.api.history(item.id)
      // An answer for a dialog closed or reopened meanwhile is dropped.
      if (props.item === item) rows.value = answer
    } catch (e) {
      if (props.item === item) failure.value = errorKey(e)
    }
  },
)
</script>

<template>
  <v-dialog
    :model-value="item !== null"
    max-width="900"
    scrollable
    @update:model-value="emit('close')"
  >
    <v-card v-if="item" data-test="history-dialog">
      <v-card-title>{{ t('priceList.historyTitle', { name }) }}</v-card-title>
      <v-card-text>
        <v-alert v-if="failure" type="error">{{ t(failure) }}</v-alert>
        <v-table v-else-if="rows" density="compact">
          <thead>
            <tr>
              <th scope="col">{{ t('priceList.effectiveFrom') }}</th>
              <th scope="col">{{ t('priceList.amount') }}</th>
              <th scope="col">{{ t('priceList.oldPrice') }}</th>
              <th scope="col">{{ t('priceList.statusColumn') }}</th>
              <th scope="col">{{ t('priceList.reason') }}</th>
              <th scope="col">{{ t('priceList.by') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.id" data-test="version">
              <td>{{ day(row.effectiveFrom) }}</td>
              <td>{{ money(row.amount) }}</td>
              <td>{{ row.previousAmount === null ? '' : money(row.previousAmount) }}</td>
              <td>{{ t(`priceList.status.${outcome(row)}`) }}</td>
              <!-- Typed by staff: shown exactly as stored, never translated. -->
              <td>{{ row.reason }}</td>
              <td>
                <div>{{ row.proposedByName }}, {{ when(row.proposedAt) }}</div>
                <div v-if="row.decidedAt" class="text-caption">
                  {{ t(`priceList.decidedBy.${outcome(row)}`, { name: row.decidedByName ?? '' }) }},
                  {{ when(row.decidedAt) }}
                </div>
              </td>
            </tr>
          </tbody>
        </v-table>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn data-test="close-history" @click="emit('close')">{{ t('priceList.close') }}</v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>
