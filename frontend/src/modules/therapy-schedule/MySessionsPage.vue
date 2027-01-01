<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import AllergyChips from '../patients/AllergyChips.vue'
import { hospitalToday } from '../price-list/priceFields'
import type { ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey } from '../settings/formatError'
import { shortTime } from '../treatment-plans/planForm'
import { createTherapyScheduleApi, type MySession, type TherapyScheduleApi } from './api'
import { plusDays, STATUS_COLORS, therapyName } from './schedule'

/** The signed-in therapist's sessions of one day, in order, with what to look out for (AHMS-65). */
const props = defineProps<{ api?: TherapyScheduleApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createTherapyScheduleApi()
const { t, locale } = useI18n()
const online = useOnline()
const lang = computed(() => locale.value as LocaleCode)
const genders = useReferenceList('gender', props.refApi)

const date = ref(hospitalToday())
const sessions = ref<MySession[] | null>(null)
const failure = ref('')
const busy = ref(false)

const genderLabel = (code: string) =>
  genders.options.value.find((option) => option.value === code)?.title ?? code

async function show(wanted: string) {
  date.value = wanted
  busy.value = true
  failure.value = ''
  try {
    sessions.value = await api.mine(wanted)
  } catch (error) {
    sessions.value = null
    failure.value = errorKey(error)
  } finally {
    busy.value = false
  }
}

onMounted(() => show(date.value))
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('mySessions.title') }}</h1>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('mySessions.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <v-btn
      variant="outlined"
      :disabled="busy || !online"
      data-test="previous"
      @click="show(plusDays(date, -1))"
      >{{ t('therapySchedule.previous') }}</v-btn
    >
    <v-btn
      variant="outlined"
      :disabled="busy || !online"
      data-test="today"
      @click="show(hospitalToday())"
      >{{ t('therapySchedule.today') }}</v-btn
    >
    <v-btn
      variant="outlined"
      :disabled="busy || !online"
      data-test="next"
      @click="show(plusDays(date, 1))"
      >{{ t('therapySchedule.next') }}</v-btn
    >
    <v-text-field
      :model-value="date"
      type="date"
      :label="t('therapySchedule.date')"
      :disabled="busy || !online"
      hide-details
      max-width="200"
      data-test="date"
      @change="show(($event.target as HTMLInputElement).value || date)"
    />
  </div>
  <p v-if="sessions && !sessions.length" data-test="empty">{{ t('mySessions.empty') }}</p>
  <v-timeline v-if="sessions?.length" side="end" density="compact" truncate-line="both">
    <v-timeline-item
      v-for="session in sessions"
      :key="session.id"
      :dot-color="STATUS_COLORS[session.status] ?? 'grey'"
      size="small"
      data-test="session"
    >
      <strong>{{ shortTime(session.time) }} – {{ shortTime(session.endsAt) }}</strong>
      · {{ session.roomName }} · {{ t(`therapySchedule.status.${session.status}`) }}
      <div>
        {{ session.patientName }} ({{ session.pid }}) · {{ genderLabel(session.sexCode) }},
        {{ t('mySessions.age', { n: formatNumber(session.age, lang) }) }}
      </div>
      <div>{{ therapyName(lang, session) }}</div>
      <div class="d-flex flex-wrap ga-2 align-center mt-1">
        <AllergyChips :status="session.allergyStatus" :allergies="session.allergies" />
        <v-chip v-if="session.sessionsLeft !== null" size="small" data-test="left">{{
          t('mySessions.left', { n: formatNumber(session.sessionsLeft, lang) })
        }}</v-chip>
      </div>
    </v-timeline-item>
  </v-timeline>
</template>
