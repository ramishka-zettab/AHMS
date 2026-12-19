<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError } from '../../core/http/apiError'
import { createReferenceDataApi, type ReferenceDataApi } from './api'
import { labelFor } from './labels'
import type { LocaleCode, RefItem, RefList } from './types'

const props = defineProps<{ api?: ReferenceDataApi }>()
const api = props.api ?? createReferenceDataApi()
const { t, locale } = useI18n()

const lists = ref<RefList[]>([])
const selectedKey = ref<string | null>(null)
const error = ref<string | null>(null)
const saving = ref(false)

const blank = () => ({ code: '', en: '', si: '', ta: '' })
const form = ref(blank())
/** Code of the item being edited, or null while adding. */
const editing = ref<string | null>(null)
const editSortOrder = ref(0)
const editActive = ref(true)

const selected = computed(() => lists.value.find((l) => l.key === selectedKey.value) ?? null)
const listOptions = computed(() => lists.value.map((l) => ({ value: l.key, title: l.name })))
const canSave = computed(
  () =>
    form.value.en.trim() !== '' &&
    (editing.value !== null || /^[A-Z0-9][A-Z0-9_]*$/.test(form.value.code)),
)

function describe(e: unknown): string {
  if (e instanceof ApiRequestError && e.status === 409) return t('referenceData.duplicate')
  if (e instanceof ApiRequestError && e.status === 403) return t('noAccess.body')
  if (e instanceof ApiRequestError && e.status === 400) return t('error.validation')
  return t('error.unknown')
}

async function load() {
  try {
    lists.value = (await api.getAllForAdmin()).lists
    selectedKey.value ??= lists.value[0]?.key ?? null
  } catch (e) {
    error.value = describe(e)
  }
}

function startEdit(item: RefItem) {
  editing.value = item.code
  form.value = {
    code: item.code,
    en: item.labels.en,
    si: item.labels.si ?? '',
    ta: item.labels.ta ?? '',
  }
  editSortOrder.value = item.sortOrder
  editActive.value = item.active
}

function reset() {
  editing.value = null
  form.value = blank()
}

async function save() {
  if (!selectedKey.value || !canSave.value) return
  saving.value = true
  error.value = null
  const labels = {
    en: form.value.en.trim(),
    si: form.value.si.trim() || null,
    ta: form.value.ta.trim() || null,
  }
  try {
    if (editing.value === null) {
      await api.addItem(selectedKey.value, form.value.code, { labels, sortOrder: null })
    } else {
      await api.updateItem(selectedKey.value, editing.value, {
        labels,
        sortOrder: editSortOrder.value,
        active: editActive.value,
      })
    }
    reset()
    await load()
  } catch (e) {
    error.value = describe(e)
  } finally {
    saving.value = false
  }
}

async function setActive(item: RefItem, active: boolean) {
  if (!selectedKey.value) return
  error.value = null
  try {
    await api.updateItem(selectedKey.value, item.code, {
      labels: item.labels,
      sortOrder: item.sortOrder,
      active,
    })
    await load()
  } catch (e) {
    error.value = describe(e)
  }
}

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('referenceData.title') }}</h1>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>
  <v-select
    v-model="selectedKey"
    :items="listOptions"
    :label="t('referenceData.list')"
    data-test="list-select"
    @update:model-value="reset"
  />
  <template v-if="selected">
    <v-table density="compact" class="mb-6" data-test="items">
      <thead>
        <tr>
          <th>{{ t('referenceData.code') }}</th>
          <th>{{ t('referenceData.labelEn') }}</th>
          <th>{{ t('referenceData.labelSi') }}</th>
          <th>{{ t('referenceData.labelTa') }}</th>
          <th>{{ t('referenceData.active') }}</th>
          <th />
        </tr>
      </thead>
      <tbody>
        <tr v-for="item in selected.items" :key="item.code" :class="{ inactive: !item.active }">
          <td>{{ item.code }}</td>
          <td>{{ item.labels.en }}</td>
          <td>{{ item.labels.si ?? '' }}</td>
          <td>{{ item.labels.ta ?? '' }}</td>
          <td>{{ item.active ? t('referenceData.yes') : t('referenceData.no') }}</td>
          <td class="text-right">
            <v-btn size="small" variant="text" data-test="edit" @click="startEdit(item)">{{
              t('referenceData.edit')
            }}</v-btn>
            <v-btn
              size="small"
              variant="text"
              data-test="toggle"
              @click="setActive(item, !item.active)"
              >{{
                item.active ? t('referenceData.deactivate') : t('referenceData.activate')
              }}</v-btn
            >
          </td>
        </tr>
      </tbody>
    </v-table>
    <h2 class="text-h6 mb-2">
      {{
        editing === null ? t('referenceData.add') : t('referenceData.editing', { code: editing })
      }}
    </h2>
    <v-form @submit.prevent="save">
      <v-text-field
        v-model="form.code"
        :label="t('referenceData.code')"
        :disabled="editing !== null"
        maxlength="49"
        :hint="t('referenceData.codeHint')"
        data-test="code"
      />
      <v-text-field
        v-model="form.en"
        maxlength="200"
        :label="t('referenceData.labelEn')"
        data-test="label-en"
      />
      <v-text-field
        v-model="form.si"
        maxlength="200"
        :label="t('referenceData.labelSi')"
        data-test="label-si"
      />
      <v-text-field
        v-model="form.ta"
        maxlength="200"
        :label="t('referenceData.labelTa')"
        data-test="label-ta"
      />
      <v-btn type="submit" color="primary" :disabled="!canSave || saving" data-test="save">{{
        t('referenceData.save')
      }}</v-btn>
      <v-btn
        v-if="editing !== null"
        variant="text"
        class="ml-2"
        data-test="cancel"
        @click="reset"
        >{{ t('referenceData.cancel') }}</v-btn
      >
    </v-form>
    <p class="text-caption mt-4">
      {{ t('referenceData.preview') }}:
      {{
        selected.items
          .filter((i) => i.active)
          .map((i) => labelFor(i.labels, locale as LocaleCode))
          .join(', ')
      }}
    </p>
  </template>
</template>

<style scoped>
.inactive {
  opacity: 0.55;
}
</style>
