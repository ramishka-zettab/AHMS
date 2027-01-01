<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { useOnline } from '../../core/useOnline'
import type { ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import { shortTime } from '../treatment-plans/planForm'
import type { ScheduleDay, Session, TherapyScheduleApi } from './api'
import { therapyName } from './schedule'

/** One booked session; while it is scheduled it can be cancelled or marked as a no-show, with a reason. */
const props = defineProps<{
  api: TherapyScheduleApi
  refApi?: ReferenceDataApi
  day: ScheduleDay
  session: Session
}>()
const emit = defineEmits<{ close: []; saved: [] }>()

const { t, te, locale } = useI18n()
const online = useOnline()
const lang = computed(() => locale.value as LocaleCode)
const cancelReasons = useReferenceList('session_cancel_reason', props.refApi)
const noShowReasons = useReferenceList('session_no_show_reason', props.refApi)
const skipReasons = useReferenceList('session_skip_reason', props.refApi)

const how = ref<'cancel' | 'no-show'>('cancel')
const reason = ref<string | null>(null)
const errors = ref<Record<string, string>>({})
const failure = ref('')
const busy = ref(false)

const reasons = computed(
  () => (how.value === 'cancel' ? cancelReasons : noShowReasons).options.value,
)
const room = computed(() => props.day.rooms.find((row) => row.id === props.session.roomId)?.name)
const therapists = computed(() =>
  props.session.therapistIds
    .map((id) => props.day.therapists.find((row) => row.id === id)?.name)
    .join(', '),
)
const reasonLabel = computed(() => {
  const list = { CANCELLED: cancelReasons, NO_SHOW: noShowReasons }[props.session.status as string]
  return (list ?? skipReasons).options.value.find((o) => o.value === props.session.reasonCode)
    ?.title
})

function choose(value: 'cancel' | 'no-show') {
  how.value = value
  reason.value = null
}

async function save() {
  if (!online.value || busy.value) return
  failure.value = ''
  errors.value = reason.value ? {} : { reasonCode: 'validation.NotBlank' }
  if (!reason.value) return
  busy.value = true
  try {
    await props.api.leave(props.session.id, how.value, reason.value)
    emit('saved')
  } catch (error) {
    errors.value = fieldErrorKeys(error, te)
    failure.value = isConflict(error) ? 'therapySchedule.notScheduled' : errorKey(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <v-dialog
    :model-value="true"
    max-width="560"
    :persistent="busy"
    @update:model-value="emit('close')"
  >
    <v-card data-test="session-dialog">
      <v-card-title class="text-wrap">{{ session.patientName }} ({{ session.pid }})</v-card-title>
      <form @submit.prevent="save">
        <v-card-text>
          <p>{{ therapyName(lang, session) }}</p>
          <p>{{ shortTime(session.time) }} – {{ shortTime(session.endsAt) }} · {{ room }}</p>
          <p>{{ therapists }}</p>
          <p data-test="status">
            {{ t(`therapySchedule.status.${session.status}`)
            }}<template v-if="session.reasonCode">
              · {{ reasonLabel ?? session.reasonCode }}</template
            >
          </p>
          <template v-if="session.status === 'SCHEDULED'">
            <v-alert v-if="failure" type="error" class="my-3" data-test="session-error">{{
              t(failure)
            }}</v-alert>
            <v-radio-group
              :model-value="how"
              :label="t('therapySchedule.leave')"
              @update:model-value="choose($event === 'no-show' ? 'no-show' : 'cancel')"
            >
              <v-radio
                value="cancel"
                :label="t('therapySchedule.cancelSession')"
                data-test="cancel"
              />
              <v-radio value="no-show" :label="t('therapySchedule.noShow')" data-test="no-show" />
            </v-radio-group>
            <v-select
              v-model="reason"
              :items="reasons"
              :label="t('therapySchedule.reason')"
              :error-messages="errors.reasonCode ? [t(errors.reasonCode)] : []"
              data-test="reason"
            />
          </template>
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="busy" data-test="close" @click="emit('close')">{{
            t('treatmentPlans.close')
          }}</v-btn>
          <v-btn
            v-if="session.status === 'SCHEDULED'"
            type="submit"
            color="error"
            :loading="busy"
            :disabled="!online"
            data-test="confirm"
            >{{ t('therapySchedule.confirm') }}</v-btn
          >
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>
</template>
