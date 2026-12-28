<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { createSettingsApi, type SettingsApi } from './api'
import { errorKey, isConflict } from './formatError'
import type { ClinicalSettingView } from './types'
import { useOnline } from './useOnline'
import { useSettingText } from './useSettingText'

type Decision = 'approve' | 'reject'

const props = defineProps<{ api?: SettingsApi }>()
const api = props.api ?? createSettingsApi()
const { t, te } = useI18n()
const { label, valueText } = useSettingText()
const online = useOnline()

const rows = ref<ClinicalSettingView[]>([])
const error = ref<string | null>(null)
/** The row as the doctor saw it when asking to decide, so its lock version is the one confirmed. */
const asking = ref<{ setting: ClinicalSettingView; decision: Decision } | null>(null)
const busy = ref(false)

const unitText = (s: ClinicalSettingView) =>
  s.unit && te(`settings.unit.${s.unit}`) ? t(`settings.unit.${s.unit}`) : ''

async function load() {
  try {
    rows.value = await api.listClinical()
  } catch (e) {
    error.value = errorKey(e)
  }
}

async function decide() {
  const request = asking.value
  if (!request || busy.value || !online.value) return
  busy.value = true
  error.value = null
  try {
    await api[request.decision](request.setting.key, request.setting.lockVersion)
    await load()
  } catch (e) {
    if (isConflict(e)) {
      error.value = 'settings.reloaded'
      await load()
    } else {
      error.value = errorKey(e)
    }
  } finally {
    busy.value = false
    asking.value = null
  }
}

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('settings.clinicalTitle') }}</h1>
  <p class="mb-4">{{ t('settings.clinicalIntro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('settings.offline')
  }}</v-alert>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ t(error) }}</v-alert>

  <v-card v-for="s in rows" :key="s.key" class="mb-4" :data-test="`setting-${s.key}`">
    <v-card-title>{{ label(s) }}</v-card-title>
    <v-card-text>
      <div data-test="in-force">
        {{ t('settings.inForce') }}: {{ valueText(s, s.value) }} {{ s.value && unitText(s) }}
      </div>
      <div data-test="waiting">
        <template v-if="s.pendingValue === null">{{ t('settings.nothingWaiting') }}</template>
        <template v-else>
          {{ t('settings.waiting') }}: {{ valueText(s, s.pendingValue) }} {{ unitText(s) }}
        </template>
      </div>
      <p v-if="s.pendingByMe" class="mt-2">{{ t('settings.secondPerson') }}</p>
    </v-card-text>
    <v-card-actions v-if="s.pendingValue !== null">
      <v-btn
        color="primary"
        :disabled="s.pendingByMe || !online || busy"
        data-test="approve"
        @click="asking = { setting: s, decision: 'approve' }"
        >{{ t('settings.approve') }}</v-btn
      >
      <v-btn
        :disabled="s.pendingByMe || !online || busy"
        data-test="reject"
        @click="asking = { setting: s, decision: 'reject' }"
        >{{ t('settings.reject') }}</v-btn
      >
    </v-card-actions>
  </v-card>

  <v-dialog
    :model-value="asking !== null"
    max-width="560"
    :persistent="busy"
    @update:model-value="asking = null"
  >
    <v-card v-if="asking" data-test="confirm-dialog">
      <v-card-title class="text-wrap">{{
        t(`settings.${asking.decision}Title`, { name: label(asking.setting) })
      }}</v-card-title>
      <v-card-text>
        <p class="mb-2">
          {{ valueText(asking.setting, asking.setting.value) }} →
          {{ valueText(asking.setting, asking.setting.pendingValue) }}
          {{ unitText(asking.setting) }}
        </p>
        <p>{{ t(`settings.${asking.decision}Note`) }}</p>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn :disabled="busy" data-test="cancel-decision" @click="asking = null">{{
          t('settings.cancel')
        }}</v-btn>
        <v-btn
          color="primary"
          :disabled="busy || !online"
          data-test="confirm-decision"
          @click="decide"
          >{{ t(`settings.${asking.decision}`) }}</v-btn
        >
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>
