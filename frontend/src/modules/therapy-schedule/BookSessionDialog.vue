<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError } from '../../core/http/apiError'
import type { LocaleCode } from '../../core/i18n'
import { formatDate, formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { nameIn, PID_MAX } from '../packages/packageForm'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import type { PatientPlans } from '../treatment-plans/api'
import { shortTime } from '../treatment-plans/planForm'
import type { ScheduleDay, TherapyScheduleApi } from './api'
import { therapyName } from './schedule'

/** Books one session at a free place of the scheduler (AHMS-65). Shown for one booking, then removed. */
const props = defineProps<{
  api: TherapyScheduleApi
  day: ScheduleDay
  time: string
  roomId: number | null
  therapistId: number | null
}>()
const emit = defineEmits<{ close: []; saved: [] }>()

const NOT_FOUND = 404
const { t, te, locale } = useI18n()
const online = useOnline()
const lang = computed(() => locale.value as LocaleCode)

const pid = ref('')
const patient = ref<PatientPlans | null>(null)
const planLineId = ref<number | null>(null)
const therapyId = ref<number | null>(null)
const roomId = ref(props.roomId)
const therapistIds = ref<number[]>(props.therapistId === null ? [] : [props.therapistId])
const errors = ref<Record<string, string>>({})
const failure = ref('')
const busy = ref(false)

const errorsFor = (field: string) => (errors.value[field] ? [t(errors.value[field])] : [])
const therapy = computed(() =>
  patient.value?.therapies.find((found) => found.id === therapyId.value),
)

/** The lines of every plan as it is now. */
const lines = computed(
  () =>
    patient.value?.plans.flatMap((plan) => {
      const current = plan.versions[0]!
      return current.lines.map((line) => ({
        value: line.id,
        therapyId: line.therapyId,
        title: t('therapySchedule.planLine', {
          therapy: therapyName(lang.value, line),
          date: formatDate(current.startDate, lang.value),
          time: shortTime(line.time),
        }),
      }))
    }) ?? [],
)
const therapyChoices = computed(() =>
  (patient.value?.therapies ?? []).map((row) => ({
    value: row.id,
    title: nameIn(lang.value, row),
  })),
)
const roomChoices = computed(() =>
  props.day.rooms
    .filter((room) => room.active && (!therapy.value || room.roomType === therapy.value.roomType))
    .map((room) => ({ value: room.id, title: room.name })),
)
const therapistChoices = computed(() =>
  props.day.therapists
    .filter(
      (row) => row.active && (!props.day.sameSexRule || row.genderCode === patient.value?.sexCode),
    )
    .map((row) => ({ value: row.id, title: row.name })),
)

/** A choice that does not fit the patient or therapy is dropped, so that it is never sent unseen. */
function dropUnfitting() {
  if (!roomChoices.value.some((room) => room.value === roomId.value)) roomId.value = null
  therapistIds.value = therapistIds.value.filter((id) =>
    therapistChoices.value.some((row) => row.value === id),
  )
}

function chooseLine(id: number | null) {
  planLineId.value = id
  const line = lines.value.find((found) => found.value === id)
  if (line) therapyId.value = line.therapyId
  dropUnfitting()
}

function chooseTherapy(id: number) {
  therapyId.value = id
  if (lines.value.find((line) => line.value === planLineId.value)?.therapyId !== id)
    planLineId.value = null
  dropUnfitting()
}

async function find() {
  const wanted = pid.value.trim()
  if (!wanted || busy.value || !online.value) return
  failure.value = ''
  errors.value = {}
  busy.value = true
  try {
    patient.value = await props.api.patient(wanted)
    planLineId.value = null
    therapyId.value = null
    dropUnfitting()
  } catch (error) {
    patient.value = null
    failure.value =
      error instanceof ApiRequestError && error.status === NOT_FOUND
        ? 'treatmentPlans.unknownPatient'
        : errorKey(error)
  } finally {
    busy.value = false
  }
}

async function save() {
  if (!online.value || busy.value || !patient.value) return
  failure.value = ''
  errors.value = {}
  if (therapyId.value === null) errors.value.therapyId = 'validation.NotBlank'
  if (roomId.value === null) errors.value.roomId = 'validation.NotBlank'
  if (!therapistIds.value.length) errors.value.therapistIds = 'validation.NotEmpty'
  if (therapyId.value === null || roomId.value === null || !therapistIds.value.length) return
  busy.value = true
  try {
    await props.api.book({
      pid: patient.value.pid,
      therapyId: therapyId.value,
      planLineId: planLineId.value,
      roomId: roomId.value,
      therapistIds: therapistIds.value,
      date: props.day.date,
      time: props.time,
    })
    emit('saved')
  } catch (error) {
    errors.value = fieldErrorKeys(error, te)
    failure.value = errorKey(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <!-- It stays open while saving, so the answer has somewhere to show. -->
  <v-dialog
    :model-value="true"
    max-width="700"
    :persistent="busy"
    @update:model-value="emit('close')"
  >
    <v-card data-test="book-dialog">
      <v-card-title class="text-wrap">{{
        t('therapySchedule.bookTitle', { date: formatDate(day.date, lang), time })
      }}</v-card-title>
      <v-card-text>
        <v-alert v-if="!online" type="warning" class="mb-3">{{
          t('therapySchedule.offline')
        }}</v-alert>
        <v-alert v-if="failure" type="error" class="mb-3" data-test="book-error">{{
          t(failure)
        }}</v-alert>
        <!-- No field shows these two, because both are chosen in the grid. -->
        <v-alert
          v-for="message in [...errorsFor('date'), ...errorsFor('time')]"
          :key="message"
          type="error"
          class="mb-3"
          data-test="time-error"
          >{{ message }}</v-alert
        >
        <form
          class="d-flex flex-wrap ga-2 align-center mb-4"
          data-test="find"
          @submit.prevent="find"
        >
          <v-text-field
            v-model="pid"
            :label="t('treatmentPlans.pid')"
            :maxlength="PID_MAX"
            hide-details
            data-test="pid"
          />
          <v-btn type="submit" :disabled="!online || busy">{{ t('treatmentPlans.find') }}</v-btn>
        </form>
        <form v-if="patient" id="book-form" data-test="book-form" @submit.prevent="save">
          <p class="mb-3">
            <strong data-test="patient">{{ patient.patientName }} ({{ patient.pid }})</strong>
          </p>
          <v-select
            v-if="lines.length"
            :model-value="planLineId"
            :items="lines"
            :label="t('therapySchedule.fromPlan')"
            clearable
            :error-messages="errorsFor('planLineId')"
            data-test="plan-line"
            @update:model-value="chooseLine"
          />
          <v-select
            :model-value="therapyId"
            :items="therapyChoices"
            :label="t('treatmentPlans.therapy')"
            :error-messages="errorsFor('therapyId')"
            data-test="therapy"
            @update:model-value="chooseTherapy"
          />
          <p v-if="therapy" class="mb-3" data-test="needs">
            {{
              t('therapySchedule.needs', {
                minutes: formatNumber(therapy.durationMinutes, lang),
                staff: formatNumber(therapy.staffCount, lang),
              })
            }}
          </p>
          <v-select
            v-model="roomId"
            :items="roomChoices"
            :label="t('therapySchedule.room')"
            :no-data-text="t('therapySchedule.noFittingRoom')"
            :error-messages="errorsFor('roomId')"
            data-test="room"
          />
          <v-select
            v-model="therapistIds"
            :items="therapistChoices"
            :label="t('therapySchedule.therapists')"
            multiple
            chips
            :no-data-text="t('therapySchedule.noFittingTherapist')"
            :hint="day.sameSexRule ? t('therapySchedule.sameSexHint') : undefined"
            persistent-hint
            :error-messages="errorsFor('therapistIds')"
            data-test="therapists"
          />
        </form>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn :disabled="busy" data-test="close" @click="emit('close')">{{
          t('treatmentPlans.close')
        }}</v-btn>
        <v-btn
          type="submit"
          form="book-form"
          color="primary"
          :loading="busy"
          :disabled="!online || !patient"
          >{{ t('therapySchedule.book') }}</v-btn
        >
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>
