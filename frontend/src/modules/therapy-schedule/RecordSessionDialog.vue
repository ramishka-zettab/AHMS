<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { unanswered } from '../../core/http/apiError'
import type { LocaleCode } from '../../core/i18n'
import { useOfflineAction } from '../../core/offline/useOfflineAction'
import AllergyChips from '../patients/AllergyChips.vue'
import type { ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import type { Outcome, SessionEnd, SessionStart, TherapyScheduleApi } from './api'
import { END, heatProblem, START, type ShownSession, type Step } from './offlineSessions'
import { therapyName } from './schedule'

/** Starts a session after its checks and blood pressure, or ends it, or skips it (AHMS-69). */
const props = defineProps<{
  api: TherapyScheduleApi
  refApi?: ReferenceDataApi
  session: ShownSession
  /** Without a server session the step is saved on this computer. */
  offline: boolean
}>()
const emit = defineEmits<{ close: []; saved: [queued: boolean, step: Step] }>()

/** The same limits as the API's request record; they catch typing errors only. */
const BP_MAX = 300
const WHOLE = /^\d{1,3}$/

const { t, te, locale } = useI18n()
const lang = computed(() => locale.value as LocaleCode)
const checks = useReferenceList('session_pre_check', props.refApi)
const reasons = useReferenceList('session_skip_reason', props.refApi)
const startOutbox = useOfflineAction<SessionStart & { sessionId: number }>({
  mode: 'OFFLINE_OK',
  entity: 'therapy_session',
  type: START,
})
const endOutbox = useOfflineAction<SessionEnd & { sessionId: number }>({
  mode: 'OFFLINE_OK',
  entity: 'therapy_session',
  type: END,
})

const starting = props.session.status === 'SCHEDULED'
const ticked = ref<string[]>([])
const systolic = ref('')
const diastolic = ref('')
const outcome = ref<Outcome>(starting ? 'SKIPPED' : 'DONE')
const reason = ref<string | null>(null)
const skipping = ref(false)
const errors = ref<Record<string, string>>({})
const failure = ref('')
const busy = ref(false)

const ending = computed(() => !starting || skipping.value)
const outcomes: Outcome[] = ['DONE', 'PARTIAL', 'SKIPPED']
/** A step waiting here must reach the server first, so the next one waits behind it. */
const queue = computed(() => props.offline || !!props.session.waiting)
const messages = (field: string) => (errors.value[field] ? [t(errors.value[field])] : [])
/** Refusals that belong to no field shown, such as a session of another day or a missing price. */
const shownFields = ['systolic', 'diastolic', 'preChecks', 'reasonCode']

const pressure = (text: string) => {
  const typed = text.trim()
  return WHOLE.test(typed) && Number(typed) >= 1 && Number(typed) <= BP_MAX ? Number(typed) : null
}

async function startProblems(start: {
  systolic: number | null
  diastolic: number | null
}): Promise<Record<string, string>> {
  const found: Record<string, string> = {}
  if (checks.options.value.some((check) => !ticked.value.includes(check.value)))
    found.preChecks = 'validation.PreCheckMissing'
  for (const field of ['systolic', 'diastolic'] as const)
    if (start[field] === null) found[field] = 'validation.Range'
  if (start.systolic === null || start.diastolic === null) return found
  if (start.diastolic >= start.systolic) found.diastolic = 'validation.BpOrder'
  else if (queue.value && props.session.usesHeat) {
    const problem = await heatProblem(start.systolic, start.diastolic)
    if (problem) found.systolic = problem
  }
  return found
}

/** Sends a step, or saves it here when the server cannot be reached. Says which, or null when nothing was done. */
async function keep(send: () => Promise<void>, save: () => Promise<unknown>) {
  if (!queue.value) {
    try {
      await send()
      return false
    } catch (error) {
      if (!unanswered(error) || !startOutbox.allowed.value) throw error
      // The blood pressure limits kept here stand in for the server's answer.
      if (!ending.value && props.session.usesHeat) {
        const problem = await heatProblem(Number(systolic.value), Number(diastolic.value))
        if (problem) {
          errors.value = { systolic: problem }
          return null
        }
      }
    }
  }
  return (await save()) ? true : null
}

/** Without the list of checks nobody can say that they were done. */
const checksUnknown = computed(() => !ending.value && (checks.loading.value || checks.failed.value))

async function submit() {
  if (busy.value || checksUnknown.value) return
  busy.value = true
  failure.value = ''
  try {
    const sessionId = props.session.id
    let queued: boolean | null
    let step: Step = { status: 'IN_PROGRESS', reasonCode: null }
    if (ending.value) {
      const end: SessionEnd = {
        outcome: outcome.value,
        reasonCode: outcome.value === 'DONE' ? null : reason.value,
        // A start still unsent here is not proof that the session runs: the server may refuse it.
        from: starting || props.session.waiting ? 'SCHEDULED' : 'IN_PROGRESS',
      }
      errors.value =
        end.outcome !== 'DONE' && !end.reasonCode ? { reasonCode: 'validation.NotBlank' } : {}
      if (errors.value.reasonCode) return
      step = { status: end.outcome, reasonCode: end.reasonCode }
      queued = await keep(
        () => props.api.end(sessionId, end),
        () => endOutbox.run({ sessionId, ...end }),
      )
    } else {
      const upper = pressure(systolic.value)
      const lower = pressure(diastolic.value)
      errors.value = await startProblems({ systolic: upper, diastolic: lower })
      if (Object.keys(errors.value).length || upper === null || lower === null) return
      const start = { systolic: upper, diastolic: lower, preChecks: ticked.value }
      queued = await keep(
        () => props.api.start(sessionId, start),
        () => startOutbox.run({ sessionId, ...start }),
      )
    }
    if (queued !== null) emit('saved', queued, step)
  } catch (error) {
    const found = fieldErrorKeys(error, te)
    errors.value = found
    const other = Object.keys(found).find((field) => !shownFields.includes(field))
    failure.value = isConflict(error)
      ? 'mySessions.changed'
      : ((other && found[other]) ?? errorKey(error))
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <v-dialog
    :model-value="true"
    max-width="640"
    :persistent="busy"
    @update:model-value="emit('close')"
  >
    <v-card data-test="record-dialog">
      <v-card-title class="text-wrap">{{ session.patientName }} ({{ session.pid }})</v-card-title>
      <form data-test="record-form" @submit.prevent="submit">
        <v-card-text>
          <p class="mb-2">{{ therapyName(lang, session) }}</p>
          <AllergyChips :status="session.allergyStatus" :allergies="session.allergies" />
          <v-alert v-if="failure" type="error" class="my-3" data-test="record-error">{{
            t(failure)
          }}</v-alert>
          <template v-if="!ending">
            <h2 class="text-h6 mt-4">{{ t('mySessions.preChecks') }}</h2>
            <v-alert v-if="checks.failed.value" type="error" data-test="checks-failed">{{
              t('mySessions.checksFailed')
            }}</v-alert>
            <v-checkbox
              v-for="check in checks.options.value"
              :key="check.value"
              v-model="ticked"
              :value="check.value"
              :label="check.title"
              density="compact"
              hide-details
              :data-test="`check-${check.value}`"
            />
            <p v-if="errors.preChecks" class="text-error" role="alert" data-test="checks-error">
              {{ t(errors.preChecks) }}
            </p>
            <h2 class="text-h6 mt-4 mb-2">{{ t('mySessions.bloodPressure') }}</h2>
            <v-row>
              <v-col cols="12" sm="6">
                <v-text-field
                  v-model="systolic"
                  :label="t('mySessions.systolic')"
                  inputmode="numeric"
                  :error-messages="messages('systolic')"
                  data-test="systolic"
                />
              </v-col>
              <v-col cols="12" sm="6">
                <v-text-field
                  v-model="diastolic"
                  :label="t('mySessions.diastolic')"
                  inputmode="numeric"
                  :error-messages="messages('diastolic')"
                  data-test="diastolic"
                />
              </v-col>
            </v-row>
            <p v-if="session.usesHeat" data-test="heat">{{ t('mySessions.heat') }}</p>
          </template>
          <template v-else>
            <v-radio-group
              v-if="!starting"
              v-model="outcome"
              :label="t('mySessions.outcome')"
              class="mt-4"
            >
              <v-radio
                v-for="value in outcomes"
                :key="value"
                :value="value"
                :label="t(`therapySchedule.status.${value}`)"
                :data-test="`outcome-${value}`"
              />
            </v-radio-group>
            <v-select
              v-if="outcome !== 'DONE'"
              v-model="reason"
              class="mt-4"
              :items="reasons.options.value"
              :label="t('therapySchedule.reason')"
              :error-messages="messages('reasonCode')"
              data-test="reason"
            />
          </template>
        </v-card-text>
        <v-card-actions class="flex-wrap">
          <v-btn v-if="starting" :disabled="busy" data-test="skip" @click="skipping = !skipping">{{
            t(skipping ? 'mySessions.startInstead' : 'mySessions.skip')
          }}</v-btn>
          <v-spacer />
          <v-btn :disabled="busy" data-test="close" @click="emit('close')">{{
            t('treatmentPlans.close')
          }}</v-btn>
          <v-btn
            type="submit"
            color="primary"
            :loading="busy"
            :disabled="(offline && !startOutbox.allowed.value) || checksUnknown"
            data-test="record-save"
            >{{ t(ending ? 'mySessions.end' : 'mySessions.start') }}</v-btn
          >
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>
</template>
