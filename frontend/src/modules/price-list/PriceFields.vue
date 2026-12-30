<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { REASON_MAX, type PriceDraft } from './priceFields'

const draft = defineModel<PriceDraft>({ required: true })
/** Message keys by field name. */
const props = defineProps<{ errors: Record<string, string> }>()
const { t } = useI18n()
const messages = (field: string) => (props.errors[field] ? [t(props.errors[field])] : [])
</script>

<template>
  <v-row>
    <v-col cols="12" sm="6">
      <v-text-field
        v-model="draft.amount"
        inputmode="decimal"
        :label="t('priceList.amount')"
        :error-messages="messages('amount')"
        data-test="amount"
      />
    </v-col>
    <v-col cols="12" sm="6">
      <v-text-field
        v-model="draft.effectiveFrom"
        type="date"
        :label="t('priceList.effectiveFrom')"
        :error-messages="messages('effectiveFrom')"
        data-test="from"
      />
    </v-col>
    <v-col cols="12">
      <v-text-field
        v-model="draft.reason"
        :label="t('priceList.reason')"
        :maxlength="REASON_MAX"
        :error-messages="messages('reason')"
        data-test="reason"
      />
    </v-col>
  </v-row>
</template>
