<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { createSettingsApi, type SettingsApi } from './api'
import { errorKey, fieldErrorKeys, isConflict } from './formatError'
import SettingHistoryDialog from './SettingHistoryDialog.vue'
import { CURRENCY_KEY, SETTING_GROUPS, type SettingView } from './types'
import { useOnline } from '../../core/useOnline'
import { useSettingText } from './useSettingText'

const props = defineProps<{ api?: SettingsApi }>()
const api = props.api ?? createSettingsApi()
const { t, te } = useI18n()
const { label, choiceName, valueText } = useSettingText()
const online = useOnline()

const settings = ref<SettingView[]>([])
/** What each input holds, by setting key. */
const drafts = ref<Record<string, string>>({})
const fieldErrors = ref<Record<string, string>>({})
const error = ref<string | null>(null)
const conflict = ref(false)
const confirming = ref(false)
const saving = ref(false)
const historyOf = ref<SettingView | null>(null)

/** What an input starts with: the latest value asked for, which for a clinical setting may be waiting. */
const original = (s: SettingView) => s.pendingValue ?? s.value ?? ''
const draft = (s: SettingView) => drafts.value[s.key] ?? ''
const isChanged = (s: SettingView) => draft(s).trim() !== original(s)
const isEmptied = (s: SettingView) => isChanged(s) && draft(s).trim() === ''

const changed = computed(() => settings.value.filter(isChanged))
const needsDoctor = computed(() => changed.value.some((s) => s.requiresClinicalApproval))
const canSave = computed(() => online.value && !saving.value && !changed.value.some(isEmptied))
const groups = computed(() =>
  SETTING_GROUPS.map((code) => ({
    code,
    rows: settings.value.filter((s) => s.group === code),
  })).filter((group) => group.rows.length > 0),
)
const currency = computed(() => settings.value.find((s) => s.key === CURRENCY_KEY)?.value ?? '')

function unitText(s: SettingView): string {
  if (!s.unit) return ''
  if (s.unit === 'MONEY') return currency.value
  return te(`settings.unit.${s.unit}`) ? t(`settings.unit.${s.unit}`) : s.unit
}

const RANGE_KEYS: Partial<Record<SettingView['type'], string>> = {
  INTEGER: 'settings.range.value',
  DECIMAL: 'settings.range.value',
  TEXT: 'settings.range.length',
  EMAIL: 'settings.range.length',
  TIME_LIST: 'settings.range.times',
}

function rangeText(s: SettingView): string {
  const key = RANGE_KEYS[s.type]
  if (!key || s.min === null || s.max === null) return ''
  return t(key, { min: String(s.min), max: String(s.max) })
}

function hintText(s: SettingView): string {
  return [s.type === 'TIME_LIST' ? t('settings.timesHint') : '', rangeText(s)]
    .filter(Boolean)
    .join(' ')
}

function inputErrors(s: SettingView): string[] {
  if (isEmptied(s)) return [t('validation.NotBlank')]
  const key = fieldErrors.value[s.key]
  return key ? [t(key)] : []
}

function setDraft(s: SettingView, value: unknown) {
  drafts.value[s.key] = value === null || value === undefined ? '' : String(value)
  delete fieldErrors.value[s.key]
}

/** Takes the server's rows. With `keepTyped`, what the user changed stays in its input. */
function show(rows: SettingView[], keepTyped = false) {
  const typed = keepTyped
    ? Object.fromEntries(changed.value.map((s) => [s.key, draft(s)]))
    : ({} as Record<string, string>)
  settings.value = rows
  drafts.value = Object.fromEntries(rows.map((s) => [s.key, typed[s.key] ?? original(s)]))
}

function clearErrors() {
  error.value = null
  conflict.value = false
  fieldErrors.value = {}
}

async function load(keepTyped = false) {
  try {
    const rows = await api.list()
    clearErrors()
    show(rows, keepTyped)
  } catch (e) {
    error.value = errorKey(e)
  }
}

function discard() {
  clearErrors()
  show(settings.value)
}

async function save() {
  if (!canSave.value || changed.value.length === 0) return
  saving.value = true
  clearErrors()
  try {
    show(
      await api.save(
        changed.value.map((s) => ({
          key: s.key,
          value: draft(s).trim(),
          lockVersion: s.lockVersion,
        })),
      ),
    )
  } catch (e) {
    error.value = errorKey(e)
    conflict.value = isConflict(e)
    fieldErrors.value = fieldErrorKeys(e, te)
  } finally {
    saving.value = false
    confirming.value = false
  }
}

onMounted(() => load())
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('settings.title') }}</h1>
  <p class="mb-4">{{ t('settings.intro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('settings.offline')
  }}</v-alert>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">
    {{ t(error) }}
    <v-btn
      v-if="conflict"
      variant="outlined"
      size="small"
      class="ml-2"
      data-test="reload"
      @click="load(true)"
      >{{ t('settings.reload') }}</v-btn
    >
  </v-alert>

  <v-card v-for="group in groups" :key="group.code" class="mb-4" :data-test="`group-${group.code}`">
    <v-card-title>{{ t(`settings.group.${group.code}`) }}</v-card-title>
    <v-card-text>
      <div
        v-for="s in group.rows"
        :key="s.key"
        class="mb-4"
        :class="{ changed: isChanged(s) }"
        :data-test="`setting-${s.key}`"
      >
        <div class="d-flex align-center ga-2">
          <strong>{{ label(s) }}</strong>
          <v-chip v-if="isChanged(s)" size="small" color="primary" data-test="changed">{{
            t('settings.changed')
          }}</v-chip>
          <v-spacer />
          <v-btn size="small" variant="text" data-test="history" @click="historyOf = s">{{
            t('settings.history')
          }}</v-btn>
        </div>

        <template v-if="s.requiresClinicalApproval">
          <div data-test="in-force">
            {{ t('settings.inForce') }}: {{ valueText(s, s.value) }} {{ s.value && unitText(s) }}
          </div>
          <div v-if="s.pendingValue !== null" data-test="waiting">
            {{ t('settings.waiting') }}: {{ valueText(s, s.pendingValue) }} {{ unitText(s) }}
          </div>
        </template>
        <div v-else-if="isChanged(s)" data-test="in-force">
          {{ t('settings.inForce') }}: {{ valueText(s, s.value) }} {{ s.value && unitText(s) }}
        </div>
        <div v-else-if="s.value === null" class="text-caption">{{ t('settings.notSet') }}</div>

        <template v-if="s.type === 'DOCUMENT'">
          <div>{{ s.value }}</div>
          <p class="text-caption">{{ t('settings.documentLater') }}</p>
        </template>
        <v-select
          v-else-if="s.type === 'CHOICE'"
          :model-value="draft(s) || null"
          :items="s.choices.map((value) => ({ value, title: choiceName(value) }))"
          :aria-label="label(s)"
          :error-messages="inputErrors(s)"
          :disabled="saving"
          density="compact"
          @update:model-value="(value) => setDraft(s, value)"
        />
        <v-text-field
          v-else
          :model-value="draft(s)"
          :type="s.type === 'INTEGER' || s.type === 'DECIMAL' ? 'number' : 'text'"
          :step="s.type === 'DECIMAL' ? 'any' : undefined"
          :aria-label="label(s)"
          :suffix="unitText(s)"
          :hint="hintText(s)"
          persistent-hint
          :error-messages="inputErrors(s)"
          :disabled="saving"
          density="compact"
          @update:model-value="(value) => setDraft(s, value)"
        />
      </div>
      <v-btn
        v-if="group.code === 'MONEY'"
        variant="outlined"
        :to="{ name: 'reference-data-admin' }"
        data-test="payment-methods"
        >{{ t('settings.paymentMethods') }}</v-btn
      >
    </v-card-text>
  </v-card>

  <div v-if="changed.length" class="d-flex ga-2 actions">
    <v-btn color="primary" :disabled="!canSave" data-test="save" @click="confirming = true">{{
      t('settings.save', { count: changed.length }, changed.length)
    }}</v-btn>
    <v-btn variant="text" :disabled="saving" data-test="discard" @click="discard">{{
      t('settings.discard')
    }}</v-btn>
  </div>

  <v-dialog v-model="confirming" max-width="640" scrollable :persistent="saving">
    <v-card data-test="confirm-dialog">
      <v-card-title>{{ t('settings.confirmTitle') }}</v-card-title>
      <v-card-text>
        <v-alert v-if="needsDoctor" type="info" class="mb-3" data-test="needs-doctor">{{
          t('settings.needsDoctor')
        }}</v-alert>
        <div v-for="s in changed" :key="s.key" class="mb-2">
          <strong>{{ label(s) }}</strong>
          <div>{{ valueText(s, s.value) }} → {{ valueText(s, draft(s).trim()) }}</div>
        </div>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn :disabled="saving" data-test="cancel-save" @click="confirming = false">{{
          t('settings.cancel')
        }}</v-btn>
        <v-btn color="primary" :disabled="!canSave" data-test="confirm-save" @click="save">{{
          t('settings.confirm')
        }}</v-btn>
      </v-card-actions>
    </v-card>
  </v-dialog>

  <SettingHistoryDialog :api="api" :setting="historyOf" @close="historyOf = null" />
</template>

<style scoped>
.changed {
  border-inline-start: 4px solid rgb(var(--v-theme-primary));
  padding-inline-start: 8px;
}
.actions {
  position: sticky;
  bottom: 0;
  padding: 12px 0;
  background: rgb(var(--v-theme-background));
}
</style>
