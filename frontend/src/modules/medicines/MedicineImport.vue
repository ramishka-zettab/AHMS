<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError } from '../../core/http/apiError'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import type { MedicinesApi } from './api'
import type { ImportReport } from './types'

const TOO_LARGE = 413
const MEDICINE_COLUMNS = {
  required:
    'name_en, form, rx_only, contains_metal, visha, external_only, bought_unit, bought_factor, base_unit, dispensed_unit, cost_price, sale_price, reorder_level',
  optional: 'name_si, name_ta, name_sanskrit, dispensed_factor',
}
const STOCK_COLUMNS = { required: 'name_en, batch_no, expiry_date, quantity, unit', optional: '' }

/** `stock`: the file brings opening stock for medicines already listed, instead of new medicines. */
/** `source`: another list that is imported the same way, with its own texts, columns and calls. */
const props = defineProps<{
  api?: MedicinesApi
  online: boolean
  stock?: boolean
  source?: {
    texts: string
    columns: { required: string; optional: string }
    check: (file: File) => Promise<ImportReport>
    add: (file: File) => Promise<ImportReport>
  }
}>()
const emit = defineEmits<{ imported: []; close: [] }>()
const { t, te } = useI18n()
const columns = computed(
  () => props.source?.columns ?? (props.stock ? STOCK_COLUMNS : MEDICINE_COLUMNS),
)
const texts = computed(
  () => props.source?.texts ?? (props.stock ? 'medicines.openingStock' : 'medicines.import'),
)

const file = ref<File | null>(null)
const report = ref<ImportReport | null>(null)
const done = ref(false)
const busy = ref(false)
const errors = ref<string[]>([])

/** A list with its own meaning for a column says so under its own texts. */
const fieldName = (field: string) => {
  const own = `${texts.value}.field.${field}`
  if (te(own)) return t(own)
  return te(`medicines.field.${field}`) ? t(`medicines.field.${field}`) : field
}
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
    const check =
      props.source?.check ?? (props.stock ? props.api!.checkStock : props.api!.checkImport)
    const add = props.source?.add ?? (props.stock ? props.api!.importStock : props.api!.importFile)
    const result = await (save ? add(chosen) : check(chosen))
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
    <h2 class="text-h6">{{ t(`${texts}.title`) }}</h2>
    <p class="mb-2">{{ t(`${texts}.hint`) }}</p>
    <p class="mb-2">
      <code class="medicines-columns">{{ columns.required }}</code>
    </p>
    <p v-if="columns.optional" class="mb-2">
      {{ t('medicines.import.optional') }}
      <code class="medicines-columns">{{ columns.optional }}</code>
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
        {{ t(`${texts}.imported`, { count: report.imported }) }}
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
