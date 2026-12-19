<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createNumberSequencesApi, type NumberSequencesApi } from './api'
import { formatErrorKey } from './formatError'
import { PREVIEW_DELAY_MS, type NumberSequenceInfo } from './types'

const FORMAT_MAX_LENGTH = 60

const props = defineProps<{ api?: NumberSequencesApi }>()
const api = props.api ?? createNumberSequencesApi()
const { t, te } = useI18n()

const rows = ref<NumberSequenceInfo[]>([])
const loadError = ref<string | null>(null)
const editing = ref<NumberSequenceInfo | null>(null)
const format = ref('')
const previewNext = ref<string | null>(null)
const fieldError = ref<string | null>(null)
const saving = ref(false)

let timer: ReturnType<typeof setTimeout> | undefined
/** Counts every preview request; an answer for an older number is dropped. */
let previewSeq = 0

const canSave = computed(
  () =>
    editing.value !== null &&
    format.value.trim() !== '' &&
    format.value !== editing.value.format &&
    !saving.value,
)

function errorText(e: unknown): string {
  return t(formatErrorKey(e, te))
}

function stopPreview() {
  clearTimeout(timer)
  previewSeq += 1
}

async function load() {
  try {
    rows.value = await api.list()
    loadError.value = null
  } catch (e) {
    loadError.value = errorText(e)
  }
}

function startEdit(row: NumberSequenceInfo) {
  stopPreview()
  editing.value = row
  format.value = row.format
  previewNext.value = row.next
  fieldError.value = null
}

function cancel() {
  stopPreview()
  editing.value = null
  fieldError.value = null
}

watch(format, (value) => {
  const row = editing.value
  if (!row) return
  stopPreview()
  if (value === row.format) {
    fieldError.value = null
    previewNext.value = row.next
    return
  }
  fieldError.value = null
  if (value.trim() === '') {
    previewNext.value = null
    return
  }
  const seq = previewSeq
  timer = setTimeout(async () => {
    try {
      const answer = await api.preview(row.docType, value)
      if (seq !== previewSeq) return
      previewNext.value = answer.next
    } catch (e) {
      if (seq !== previewSeq) return
      previewNext.value = null
      fieldError.value = errorText(e)
    }
  }, PREVIEW_DELAY_MS)
})

async function save() {
  const row = editing.value
  if (!row || !canSave.value) return
  stopPreview()
  saving.value = true
  fieldError.value = null
  try {
    await api.changeFormat(row.docType, format.value)
    editing.value = null
    await load()
  } catch (e) {
    fieldError.value = errorText(e)
  } finally {
    saving.value = false
  }
}

onMounted(load)
onBeforeUnmount(stopPreview)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('numberSequences.title') }}</h1>
  <p class="mb-4">{{ t('numberSequences.intro') }}</p>
  <v-alert v-if="loadError" type="error" class="mb-4" data-test="error">{{ loadError }}</v-alert>
  <v-table density="compact" class="mb-6" data-test="sequences">
    <thead>
      <tr>
        <th>{{ t('numberSequences.docType') }}</th>
        <th>{{ t('numberSequences.format') }}</th>
        <th>{{ t('numberSequences.reset') }}</th>
        <th>{{ t('numberSequences.lastValue') }}</th>
        <th>{{ t('numberSequences.next') }}</th>
        <th />
      </tr>
    </thead>
    <tbody>
      <tr v-for="row in rows" :key="row.docType">
        <td>{{ row.name }}</td>
        <td>
          <code>{{ row.format }}</code>
        </td>
        <td>{{ t(`numberSequences.resetRule.${row.reset}`) }}</td>
        <td>{{ row.lastValue }}</td>
        <td>{{ row.next }}</td>
        <td class="text-right">
          <v-btn size="small" variant="text" data-test="edit" @click="startEdit(row)">{{
            t('numberSequences.edit')
          }}</v-btn>
        </td>
      </tr>
    </tbody>
  </v-table>
  <section v-if="editing" data-test="editor">
    <h2 class="text-h6 mb-2">{{ t('numberSequences.editing', { name: editing.name }) }}</h2>
    <v-form @submit.prevent="save">
      <v-text-field
        v-model="format"
        :label="t('numberSequences.format')"
        :maxlength="FORMAT_MAX_LENGTH"
        :hint="t('numberSequences.formatHint')"
        persistent-hint
        :error-messages="fieldError ? [fieldError] : []"
        data-test="format"
      />
      <p class="mt-4" data-test="reset-rule">
        {{ t(`numberSequences.resetRule.${editing.reset}`) }}
      </p>
      <p class="text-caption mb-4">{{ t('numberSequences.fixedNote') }}</p>
      <p class="mb-4" data-test="preview">
        {{ t('numberSequences.preview') }}: <strong>{{ previewNext ?? '' }}</strong>
      </p>
      <v-btn type="submit" color="primary" :disabled="!canSave" data-test="save">{{
        t('numberSequences.save')
      }}</v-btn>
      <v-btn variant="text" class="ml-2" data-test="cancel" @click="cancel">{{
        t('numberSequences.cancel')
      }}</v-btn>
    </v-form>
  </section>
</template>
