<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { formatDate, formatDateTime, formatNumber } from '../../core/i18n/formats'
import { nameIn } from '../packages/packageForm'
import type { DayState, PatientPlans, Plan, PlanLine } from './api'
import { shortTime } from './planForm'

/** One plan against its package, with its earlier versions (AHMS-61). */
const props = defineProps<{ plan: Plan; patient: PatientPlans; canChange: boolean }>()
const emit = defineEmits<{ change: [] }>()

const COLORS: Record<DayState, string | undefined> = {
  USED: 'success',
  IN_PACKAGE: 'primary',
  SEPARATE: 'warning',
  NOT_USED: undefined,
}
const { t, locale } = useI18n()
const lang = computed(() => locale.value as LocaleCode)
const current = computed(() => props.plan.versions[0]!)
const row = computed(() =>
  props.patient.packages.find((found) => found.id === current.value.entitlementId),
)
const comparison = computed(() => props.plan.comparison)
const number = (value: number) => formatNumber(value, lang.value)
const therapyName = (line: PlanLine) =>
  nameIn(lang.value, {
    nameEn: line.therapyNameEn,
    nameSi: line.therapyNameSi,
    nameTa: line.therapyNameTa,
  })
</script>

<template>
  <v-card class="pa-4 mb-4" data-test="plan">
    <div class="d-flex flex-wrap ga-2 align-center mb-2">
      <h2 class="text-h6">
        {{ t('treatmentPlans.from', { date: formatDate(current.startDate, lang) }) }}
      </h2>
      <span v-if="plan.admissionNo">{{
        t('treatmentPlans.admission', { no: plan.admissionNo })
      }}</span>
      <v-spacer />
      <v-btn :disabled="!canChange" data-test="change" @click="emit('change')">{{
        t('treatmentPlans.change')
      }}</v-btn>
    </div>

    <v-table density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('treatmentPlans.therapy') }}</th>
          <th scope="col">{{ t('treatmentPlans.days') }}</th>
          <th scope="col">{{ t('treatmentPlans.frequencyLabel') }}</th>
          <th scope="col">{{ t('treatmentPlans.time') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="line in current.lines" :key="line.id" data-test="plan-line">
          <td>{{ therapyName(line) }}</td>
          <td>
            {{
              t('treatmentPlans.dayRange', { from: number(line.fromDay), to: number(line.toDay) })
            }}
          </td>
          <td>{{ t(`treatmentPlans.frequency.${line.frequency}`) }}</td>
          <td>{{ shortTime(line.time) }}</td>
        </tr>
      </tbody>
    </v-table>

    <h3 class="text-subtitle-1 mt-4">{{ t('treatmentPlans.comparison') }}</h3>
    <p data-test="package-line">
      {{
        row
          ? t('treatmentPlans.packageLine', {
              no: row.entitlementNo,
              name: nameIn(lang, row),
              date: formatDate(row.validTo, lang),
            })
          : t(
              current.entitlementId === null
                ? 'treatmentPlans.noPackage'
                : 'treatmentPlans.cancelledPackage',
            )
      }}
    </p>
    <p data-test="numbers">
      {{ t('treatmentPlans.plannedDays', { n: number(comparison.plannedDays) }) }}
      <template v-if="row">
        · {{ t('treatmentPlans.packageSessions', { n: number(row.sessionsTotal) }) }} ·
        {{ t('treatmentPlans.usedSessions', { n: number(row.sessionsUsed) }) }}
      </template>
    </p>
    <v-alert v-if="comparison.separateDays" type="warning" class="my-2" data-test="separate">{{
      t('treatmentPlans.separateDays', { n: number(comparison.separateDays) })
    }}</v-alert>
    <ul class="d-flex flex-wrap ga-2 pa-0" style="list-style: none">
      <li v-for="day in comparison.days" :key="day.date">
        <v-chip size="small" :color="COLORS[day.state]" data-test="day"
          >{{ formatDate(day.date, lang) }} ·
          {{ t(`treatmentPlans.dayState.${day.state}`) }}</v-chip
        >
      </li>
    </ul>

    <details v-if="plan.versions.length > 1" class="mt-4" data-test="earlier">
      <summary>{{ t('treatmentPlans.earlier') }}</summary>
      <div v-for="version in plan.versions.slice(1)" :key="version.version" class="mt-2">
        <strong>{{
          t('treatmentPlans.version', {
            n: number(version.version),
            date: formatDateTime(version.createdAt, lang),
          })
        }}</strong>
        <ul class="ml-6">
          <li>{{ t('treatmentPlans.from', { date: formatDate(version.startDate, lang) }) }}</li>
          <li v-for="line in version.lines" :key="line.id">
            {{ therapyName(line) }} ·
            {{
              t('treatmentPlans.dayRange', { from: number(line.fromDay), to: number(line.toDay) })
            }}
            · {{ t(`treatmentPlans.frequency.${line.frequency}`) }} · {{ shortTime(line.time) }}
          </li>
        </ul>
      </div>
    </details>
  </v-card>
</template>
