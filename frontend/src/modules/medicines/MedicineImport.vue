<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError } from '../../core/http/apiError'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import type { MedicinesApi } from './api'
import type { ImportReport } from './types'

const TOO_LARGE = 413

const props = defineProps<{ api: MedicinesApi; online: boolean }>()
const emit = defineEmits<{ imported: []; close: [] }>()
const { t, te } = useI18n()

const file = ref<File | null>(null)
const report = ref<ImportReport | null>(null)
const done = ref(false)
const busy = ref(false)
const errors = ref<string[]>([])

const fieldName = (field: string) =>
  te(`medicines.field.${field}`) ? t(`medicines.field.${field}`) : field
const message = (key: string) => (te(key) ? t(key) : t('validation.invalid'))

function choose(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0] ?? null
  // A report belongs to the file it was made from.
  report.value = null
  done.value = false
  errors.value = []
}

async function send(save: boolean) {
  const chosen = file.value
  if (!chosen || busy.value || !props.online) return
  busy.value = true
  errors.value = []
  try {
    const result = await (save ? props.api.importFile(chosen) : props.api.checkImport(chosen))
    // The user may have chosen another file meanwhile.
    if (file.value !== chosen) return
    report.value = result
    done.value = save
    if (save) emit('imported')
  } catch (error) {
    const fields = Object.values(fieldErrorKeys(error, te))
    const tooLarge = error instanceof ApiRequestError && error.status === TOO_LARGE
    errors.value = tooLarge
      ? ['medicines.import.tooLarge']
      : fields.length
        ? fields
        : [errorKey(error)]
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <v-card class="pa-4 mb-4" data-test="import">
    <h2 class="text-h6">{{ t('medicines.import.title') }}</h2>
    <p class="mb-2">{{ t('medicines.import.hint') }}</p>
    <p class="mb-2">
      <code class="medicines-columns"
        >name_en, form, rx_only, contains_metal, visha, external_only, bought_unit, bought_factor,
        base_unit, dispensed_unit, cost_price, sale_price, reorder_level</code
      >
    </p>
    <p class="mb-2">
      {{ t('medicines.import.optional') }}
      <code class="medicines-columns">name_si, name_ta, name_sanskrit, dispensed_factor</code>
    </p>
    <v-alert v-if="errors.length" type="error" class="mb-2" data-test="import-error">
      <p v-for="key in errors" :key="key">{{ t(key) }}</p>
    </v-alert>
    <label class="d-block mb-2">
      {{ t('medicines.import.file') }}
      <input type="file" accept=".csv,.xlsx" data-test="file" @change="choose" />
    </label>
    <div class="d-flex flex-wrap ga-2">
      <v-btn
        color="primary"
        :disabled="!file || !online"
        :loading="busy"
        data-test="check"
        @click="send(false)"
        >{{ t('medicines.import.check') }}</v-btn
      >
      <v-btn
        v-if="report && !done"
        color="primary"
        :disabled="!report.rowsOk || busy || !online"
        data-test="confirm-import"
        @click="send(true)"
        >{{ t('medicines.import.confirm', { count: report.rowsOk }) }}</v-btn
      >
      <v-btn variant="text" data-test="close-import" @click="emit('close')">{{
        t('medicines.close')
      }}</v-btn>
    </div>
    <div v-if="report" class="mt-3" data-test="report">
      <p v-if="done" class="font-weight-bold">
        {{ t('medicines.import.imported', { count: report.imported }) }}
      </p>
      <p>
        {{ t('medicines.import.summary', { read: report.rowsRead, ok: report.rowsOk }) }}
      </p>
      <p v-if="report.unknownColumns.length">
        {{ t('medicines.import.unknownColumns', { names: report.unknownColumns.join(', ') }) }}
      </p>
      <p v-if="report.missingColumns.length">
        {{ t('medicines.import.missingColumns', { names: report.missingColumns.join(', ') }) }}
      </p>
      <v-table v-if="report.rejected.length" density="compact">
        <thead>
          <tr>
            <th scope="col">{{ t('medicines.import.row') }}</th>
            <th scope="col">{{ t('medicines.import.problems') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="rejected in report.rejected" :key="rejected.row">
            <td>{{ rejected.row }}</td>
            <td>
              <div v-for="issue in rejected.issues" :key="issue.field + issue.messageKey">
                {{ fieldName(issue.field) }}: {{ message(issue.messageKey) }}
              </div>
            </td>
          </tr>
        </tbody>
      </v-table>
    </div>
  </v-card>
</template>

<style scoped>
.medicines-columns {
  white-space: normal;
}
</style>
