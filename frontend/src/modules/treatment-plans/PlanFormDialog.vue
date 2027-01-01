<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { useOnline } from '../../core/useOnline'
import { nameIn } from '../packages/packageForm'
import { hospitalToday } from '../price-list/priceFields'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import { FREQUENCIES, type PatientPlans, type Plan, type TreatmentPlansApi } from './api'
import { DAY, draftOf, LINES_MAX, newLine, readPlan } from './planForm'

/** A new plan, or a new version of `plan` (AHMS-61). Shown for one save, then removed. */
const props = defineProps<{ api: TreatmentPlansApi; patient: PatientPlans; plan: Plan | null }>()
const emit = defineEmits<{ close: []; saved: [] }>()

const { t, te, locale } = useI18n()
const online = useOnline()
// One key for the whole dialog: a second try after a lost answer finds the plan instead of making another.
const requestKey = crypto.randomUUID()

const current = props.plan?.versions[0] ?? null
const draft = ref(draftOf(current, hospitalToday()))
const errors = ref<Record<string, string>>({})
const failure = ref('')
const busy = ref(false)

const lang = computed(() => locale.value as LocaleCode)
const errorsFor = (field: string) => (errors.value[field] ? [t(errors.value[field])] : [])

/** The therapies in use, and the ones the plan already has even after they were retired. */
const therapyChoices = computed(() => {
  const choices = props.patient.therapies.map((therapy) => ({
    value: therapy.id,
    title: nameIn(lang.value, therapy),
  }))
  for (const line of current?.lines ?? [])
    if (!choices.some((choice) => choice.value === line.therapyId))
      choices.push({
        value: line.therapyId,
        title: nameIn(lang.value, {
          nameEn: line.therapyNameEn,
          nameSi: line.therapyNameSi,
          nameTa: line.therapyNameTa,
        }),
      })
  return choices
})
const packageChoices = computed(() => {
  const choices = props.patient.packages.map((row) => ({
    value: row.id,
    title: `${row.entitlementNo} · ${nameIn(lang.value, row)}`,
  }))
  const kept = current?.entitlementId
  if (kept != null && !choices.some((choice) => choice.value === kept))
    choices.push({ value: kept, title: t('treatmentPlans.cancelledPackage') })
  return choices
})
const frequencyChoices = computed(() =>
  FREQUENCIES.map((value) => ({ value, title: t(`treatmentPlans.frequency.${value}`) })),
)

function removeLine(index: number) {
  draft.value.lines.splice(index, 1)
  // The errors are named by position, so they no longer fit.
  errors.value = {}
}

async function save() {
  if (!online.value || busy.value) return
  failure.value = ''
  const read = readPlan(draft.value)
  errors.value = read.errors
  if (!read.plan) return
  busy.value = true
  try {
    if (props.plan && current) await props.api.change(props.plan.id, current.version, read.plan)
    else await props.api.create(props.patient.pid, requestKey, read.plan)
    emit('saved')
  } catch (error) {
    errors.value = fieldErrorKeys(error, te)
    failure.value = isConflict(error) ? 'treatmentPlans.conflict' : errorKey(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <!-- It stays open while saving, so the answer has somewhere to show. -->
  <v-dialog
    :model-value="true"
    max-width="1000"
    :persistent="busy"
    @update:model-value="emit('close')"
  >
    <v-card data-test="plan-dialog">
      <v-card-title class="text-wrap">{{
        t(plan ? 'treatmentPlans.changeTitle' : 'treatmentPlans.add', { name: patient.patientName })
      }}</v-card-title>
      <form data-test="plan-form" @submit.prevent="save">
        <v-card-text>
          <p v-if="plan" class="mb-3">{{ t('treatmentPlans.versionNote') }}</p>
          <v-alert v-if="!online" type="warning" class="mb-3">{{
            t('treatmentPlans.offline')
          }}</v-alert>
          <v-alert v-if="failure" type="error" class="mb-3" data-test="form-error">{{
            t(failure)
          }}</v-alert>
          <v-row>
            <v-col cols="12" sm="4">
              <v-text-field
                v-model="draft.startDate"
                type="date"
                :label="t('treatmentPlans.startDate')"
                :error-messages="errorsFor('plan.startDate')"
                data-test="start-date"
              />
            </v-col>
            <v-col cols="12" sm="8">
              <v-select
                v-model="draft.entitlementId"
                :items="packageChoices"
                :label="t('treatmentPlans.package')"
                :hint="t('treatmentPlans.packageHint')"
                persistent-hint
                clearable
                :error-messages="errorsFor('plan.entitlementId')"
                data-test="package"
              />
            </v-col>
          </v-row>
          <fieldset
            v-for="(line, i) in draft.lines"
            :key="i"
            class="pa-3 my-3 rounded border"
            data-test="line"
          >
            <legend class="px-1">{{ t('treatmentPlans.line', { n: i + 1 }) }}</legend>
            <v-row>
              <v-col cols="12" sm="4">
                <v-select
                  v-model="line.therapyId"
                  :items="therapyChoices"
                  :label="t('treatmentPlans.therapy')"
                  :error-messages="errorsFor(`plan.lines[${i}].therapyId`)"
                  data-test="therapy"
                />
              </v-col>
              <v-col cols="6" sm="2">
                <v-text-field
                  v-model="line.fromDay"
                  :label="t('treatmentPlans.fromDay')"
                  inputmode="numeric"
                  :maxlength="String(DAY.max).length"
                  :error-messages="errorsFor(`plan.lines[${i}].fromDay`)"
                  data-test="from-day"
                />
              </v-col>
              <v-col cols="6" sm="2">
                <v-text-field
                  v-model="line.toDay"
                  :label="t('treatmentPlans.toDay')"
                  inputmode="numeric"
                  :maxlength="String(DAY.max).length"
                  :error-messages="errorsFor(`plan.lines[${i}].toDay`)"
                  data-test="to-day"
                />
              </v-col>
              <v-col cols="12" sm="4">
                <v-select
                  v-model="line.frequency"
                  :items="frequencyChoices"
                  :label="t('treatmentPlans.frequencyLabel')"
                  data-test="frequency"
                />
              </v-col>
              <v-col cols="6" sm="3">
                <v-text-field
                  v-model="line.time"
                  type="time"
                  :label="t('treatmentPlans.time')"
                  :error-messages="errorsFor(`plan.lines[${i}].time`)"
                  data-test="time"
                />
              </v-col>
              <v-col cols="6" sm="3">
                <v-btn
                  variant="text"
                  :disabled="draft.lines.length === 1"
                  :aria-label="t('treatmentPlans.removeLine', { n: i + 1 })"
                  data-test="remove-line"
                  @click="removeLine(i)"
                  >{{ t('treatmentPlans.remove') }}</v-btn
                >
              </v-col>
            </v-row>
          </fieldset>
          <v-btn
            :disabled="draft.lines.length >= LINES_MAX"
            data-test="add-line"
            @click="draft.lines.push(newLine())"
            >{{ t('treatmentPlans.addLine') }}</v-btn
          >
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="busy" data-test="close" @click="emit('close')">{{
            t('treatmentPlans.close')
          }}</v-btn>
          <v-btn type="submit" color="primary" :loading="busy" :disabled="!online">{{
            t('treatmentPlans.save')
          }}</v-btn>
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>
</template>
