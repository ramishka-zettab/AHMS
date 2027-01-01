<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import type { BedChange, BedState } from './api'
import { actionKey, needsReason } from './beds'

/** Changes the state of one bed, with a reason where one is needed (AHMS-74, AHMS-79). */
const props = defineProps<{
  /** What the staff call the bed. */
  name: string
  from: BedState
  /** The mark of the state shown. */
  seen: string
  choices: BedState[]
  /** Answers with a message key when nothing was done, because this computer may not do it now. */
  save: (change: BedChange) => Promise<string | null>
}>()
const emit = defineEmits<{ close: []; saved: [] }>()

// As the server's request record.
const REASON_MAX = 200
const { t, te } = useI18n()
const to = ref(props.choices[0]!)
const reason = ref('')
const errors = ref<Record<string, string>>({})
const failure = ref('')
const busy = ref(false)
/** One mark for each change as typed: a second try after a lost answer changes the bed once. */
let tried = { what: '', mark: '' }
const reasonNeeded = computed(() => needsReason(props.from, to.value))

async function submit() {
  if (busy.value) return
  const typed = reason.value.trim()
  failure.value = ''
  errors.value = reasonNeeded.value && !typed ? { reason: 'validation.NotBlank' } : {}
  if (errors.value.reason) return
  busy.value = true
  try {
    const what = { from: props.from, to: to.value, reason: reasonNeeded.value ? typed : null }
    if (tried.what !== JSON.stringify(what))
      tried = { what: JSON.stringify(what), mark: crypto.randomUUID() }
    const refused = await props.save({ ...what, seen: props.seen, mark: tried.mark })
    if (refused) failure.value = refused
    else emit('saved')
  } catch (error) {
    errors.value = fieldErrorKeys(error, te)
    failure.value = isConflict(error) ? 'beds.changed' : errors.value.reason ? '' : errorKey(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <v-dialog
    :model-value="true"
    max-width="480"
    :persistent="busy"
    @update:model-value="emit('close')"
  >
    <v-card data-test="bed-dialog">
      <v-card-title class="text-wrap">{{ name }}</v-card-title>
      <form data-test="bed-form" @submit.prevent="submit">
        <v-card-text>
          <p class="mb-2">{{ t('beds.now', { state: t(`beds.state.${from}`) }) }}</p>
          <v-alert v-if="failure" type="error" class="mb-3" data-test="bed-error">{{
            t(failure)
          }}</v-alert>
          <v-radio-group v-model="to" :label="t('beds.what')">
            <v-radio
              v-for="choice in choices"
              :key="choice"
              :value="choice"
              :label="t(actionKey(from, choice))"
              :data-test="`to-${choice}`"
            />
          </v-radio-group>
          <v-text-field
            v-if="reasonNeeded"
            v-model="reason"
            :label="t('beds.reason')"
            :hint="t('beds.reasonHint')"
            persistent-hint
            :maxlength="REASON_MAX"
            :error-messages="errors.reason ? [t(errors.reason)] : []"
            data-test="reason"
          />
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="busy" data-test="close" @click="emit('close')">{{
            t('treatmentPlans.close')
          }}</v-btn>
          <v-btn type="submit" color="primary" :loading="busy" data-test="bed-save">{{
            t('treatmentPlans.save')
          }}</v-btn>
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>
</template>
