<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import type { LocaleCode } from '../reference-data/types'
import { useReferenceList } from '../reference-data/useReferenceList'
import type { Medicine } from './api'
import {
  blankLine,
  DOSE_MAX,
  isExternal,
  MAX_LINES,
  validDays,
  validQty,
  type LineDraft,
} from './lineDraft'

const props = defineProps<{ medicines: Medicine[]; referenceApi?: ReferenceDataApi }>()
const lines = defineModel<LineDraft[]>({ required: true })
const { t, locale } = useI18n()

const frequencies = useReferenceList('medicine_frequency', props.referenceApi)
const whens = useReferenceList('medicine_when', props.referenceApi)
const units = useReferenceList('stock_unit', props.referenceApi)

const medicineName = (medicine: Medicine) =>
  labelFor(
    { en: medicine.nameEn, si: medicine.nameSi ?? '', ta: medicine.nameTa ?? '' },
    locale.value as LocaleCode,
  )
const options = computed(() =>
  props.medicines.map((medicine) => ({
    value: medicine.itemId,
    title: `${medicineName(medicine)} (${medicine.code})`,
  })),
)
const medicineOf = (line: LineDraft) => props.medicines.find((m) => m.itemId === line.itemId)
/** A retired unit still names what a medicine is given in. */
function unitOf(line: LineDraft): string {
  const code = medicineOf(line)?.unit
  const item = units.items.value.find((u) => u.code === code)
  return item ? labelFor(item.labels, locale.value as LocaleCode) : (code ?? '')
}
const remove = (at: number) => (lines.value = lines.value.filter((_, i) => i !== at))
</script>

<template>
  <v-card v-for="(line, i) in lines" :key="line.key" class="pa-4 mb-3" :data-test="`line-${i}`">
    <div class="d-flex flex-wrap align-center ga-3 mb-2">
      <h3 class="text-subtitle-1">{{ t('prescriptions.line', { number: i + 1 }) }}</h3>
      <v-chip v-if="isExternal(line, medicineOf(line))" size="small" :data-test="`external-${i}`">{{
        t('prescriptions.external')
      }}</v-chip>
      <v-spacer />
      <v-btn
        v-if="lines.length > 1"
        variant="text"
        size="small"
        :data-test="`remove-${i}`"
        @click="remove(i)"
        >{{ t('prescriptions.removeLine', { number: i + 1 }) }}</v-btn
      >
    </div>
    <v-row dense>
      <v-col cols="12">
        <v-autocomplete
          v-model="line.itemId"
          :items="options"
          :label="t('prescriptions.medicine')"
          :no-data-text="t('prescriptions.noMedicine')"
          :data-test="`medicine-${i}`"
        />
      </v-col>
      <v-col cols="12" sm="6">
        <v-text-field
          v-model="line.dose"
          :maxlength="DOSE_MAX"
          :label="t('prescriptions.dose')"
          :data-test="`dose-${i}`"
        />
      </v-col>
      <v-col cols="12" sm="6">
        <v-select
          v-model="line.frequencyCode"
          :items="frequencies.options.value"
          :label="t('prescriptions.frequency')"
          :data-test="`frequency-${i}`"
          clearable
        />
      </v-col>
      <v-col cols="12" sm="6">
        <v-select
          v-model="line.whenCode"
          :items="whens.options.value"
          :label="t('prescriptions.when')"
          :data-test="`when-${i}`"
          clearable
        />
      </v-col>
      <v-col cols="6" sm="3">
        <v-text-field
          v-model="line.days"
          inputmode="numeric"
          :label="t('prescriptions.days')"
          :error-messages="line.days && !validDays(line.days) ? [t('prescriptions.badDays')] : []"
          :data-test="`days-${i}`"
        />
      </v-col>
      <v-col cols="6" sm="3">
        <v-text-field
          v-model="line.qty"
          inputmode="decimal"
          :label="t('prescriptions.qty')"
          :suffix="unitOf(line)"
          :error-messages="line.qty && !validQty(line.qty) ? [t('prescriptions.badQty')] : []"
          :data-test="`qty-${i}`"
        />
      </v-col>
    </v-row>
  </v-card>
  <v-btn
    variant="outlined"
    class="mb-4"
    data-test="add-line"
    :disabled="lines.length >= MAX_LINES"
    @click="lines = [...lines, blankLine()]"
    >{{ t('prescriptions.addLine') }}</v-btn
  >
</template>
