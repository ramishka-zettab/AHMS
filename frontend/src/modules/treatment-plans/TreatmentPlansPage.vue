<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError, unanswered } from '../../core/http/apiError'
import { useOnline } from '../../core/useOnline'
import { PID_MAX } from '../packages/packageForm'
import { errorKey } from '../settings/formatError'
import {
  createTreatmentPlansApi,
  type PatientPlans,
  type Plan,
  type TreatmentPlansApi,
} from './api'
import PlanCard from './PlanCard.vue'
import PlanFormDialog from './PlanFormDialog.vue'

/** Treatment plans, typed from the doctor's paper or the bed-head ticket (AHMS-61, Q18). */
const props = defineProps<{ api?: TreatmentPlansApi }>()
const api = props.api ?? createTreatmentPlansApi()
const NOT_FOUND = 404
const { t } = useI18n()
const online = useOnline()

const pid = ref('')
const patient = ref<PatientPlans | null>(null)
const failure = ref('')
const done = ref(false)
const busy = ref(false)
/** The plan in the form; `plan` is null for a new one. */
const editing = ref<{ plan: Plan | null } | null>(null)

async function load(wanted: string) {
  failure.value = ''
  busy.value = true
  try {
    patient.value = await api.lookup(wanted)
  } catch (error) {
    // Without an answer, what is on screen for this patient is still the last known.
    if (!unanswered(error) || patient.value?.pid !== wanted) patient.value = null
    failure.value =
      error instanceof ApiRequestError && error.status === NOT_FOUND
        ? 'treatmentPlans.unknownPatient'
        : errorKey(error)
  } finally {
    busy.value = false
  }
}

async function find() {
  const wanted = pid.value.trim()
  if (!wanted || busy.value || !online.value) return
  done.value = false
  await load(wanted)
}

function open(plan: Plan | null) {
  editing.value = { plan }
  done.value = false
}

/** Reads again also when nothing seemed saved: the answer may be lost, or someone else changed the plan. */
async function closed() {
  editing.value = null
  if (patient.value && online.value) await load(patient.value.pid)
}

async function saved() {
  done.value = true
  await closed()
}
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('treatmentPlans.title') }}</h1>
  <p class="mb-4">{{ t('treatmentPlans.intro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('treatmentPlans.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <v-alert v-if="done" type="success" class="mb-4" data-test="done">{{
    t('treatmentPlans.saved')
  }}</v-alert>

  <v-card class="pa-4 mb-4">
    <form class="d-flex flex-wrap ga-2 align-center" data-test="find" @submit.prevent="find">
      <v-text-field
        v-model="pid"
        :label="t('treatmentPlans.pid')"
        :maxlength="PID_MAX"
        max-width="320"
        hide-details
        data-test="pid"
      />
      <v-btn type="submit" color="primary" :disabled="!online || busy">{{
        t('treatmentPlans.find')
      }}</v-btn>
    </form>
  </v-card>

  <template v-if="patient">
    <div class="d-flex flex-wrap ga-2 align-center mb-4">
      <strong data-test="patient">{{ patient.patientName }} ({{ patient.pid }})</strong>
      <span v-if="patient.admissionNo">{{
        t('treatmentPlans.admission', { no: patient.admissionNo })
      }}</span>
      <v-spacer />
      <v-btn
        color="primary"
        :disabled="!online || !patient.therapies.length"
        data-test="add"
        @click="open(null)"
        >{{ t('treatmentPlans.newPlan') }}</v-btn
      >
    </div>
    <v-alert v-if="!patient.therapies.length" type="info" class="mb-4" data-test="no-therapies">{{
      t('treatmentPlans.noTherapies')
    }}</v-alert>
    <p v-if="!patient.plans.length" data-test="empty">{{ t('treatmentPlans.empty') }}</p>
    <PlanCard
      v-for="plan in patient.plans"
      :key="plan.id"
      :plan="plan"
      :patient="patient"
      :can-change="online"
      @change="open(plan)"
    />
    <PlanFormDialog
      v-if="editing"
      :api="api"
      :patient="patient"
      :plan="editing.plan"
      @close="closed"
      @saved="saved"
    />
  </template>
</template>
