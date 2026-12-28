<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatDateTime } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import type { SettingsApi } from './api'
import { errorKey } from './formatError'
import type { SettingHistoryEntry, SettingView } from './types'
import { useSettingText } from './useSettingText'

const props = defineProps<{ api: SettingsApi; setting: SettingView | null }>()
const emit = defineEmits<{ close: [] }>()
const { t, locale } = useI18n()
const { label, valueText } = useSettingText()

const entries = ref<SettingHistoryEntry[] | null>(null)
const error = ref<string | null>(null)

watch(
  () => props.setting,
  async (setting) => {
    entries.value = null
    error.value = null
    if (!setting) return
    try {
      const answer = await props.api.history(setting.key)
      // An answer for a dialog closed or reopened meanwhile is dropped.
      if (props.setting === setting) entries.value = answer
    } catch (e) {
      if (props.setting === setting) error.value = errorKey(e)
    }
  },
)
</script>

<template>
  <v-dialog
    :model-value="setting !== null"
    max-width="640"
    scrollable
    @update:model-value="emit('close')"
  >
    <v-card v-if="setting" data-test="history-dialog">
      <v-card-title>{{ t('settings.historyTitle', { name: label(setting) }) }}</v-card-title>
      <v-card-text>
        <v-alert v-if="error" type="error">{{ t(error) }}</v-alert>
        <p v-else-if="entries && entries.length === 0">{{ t('settings.historyEmpty') }}</p>
        <v-list v-else>
          <v-list-item v-for="(entry, index) in entries ?? []" :key="index">
            <div>
              <strong>{{ t(`settings.action.${entry.action}`) }}</strong>
              : {{ valueText(setting, entry.oldValue) }} → {{ valueText(setting, entry.newValue) }}
            </div>
            <div class="text-caption">
              {{ formatDateTime(entry.changedAt, locale as LocaleCode) }},
              {{ t('settings.changedBy', { user: entry.changedBy }) }}
            </div>
          </v-list-item>
        </v-list>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn data-test="close-history" @click="emit('close')">{{ t('settings.close') }}</v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>
