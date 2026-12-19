<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createTempNumbersApi, type TempNumberMapping, type TempNumbersApi } from './tempNumberApi'

/**
 * "TMP-REC1-0001 → PID000123": shown on the patient banner while printed documents still carry the temporary number.
 * `canReissue` is whether the signed-in user may mark them as reissued (the server checks it again).
 */
const props = defineProps<{ permanentNumber: string; canReissue?: boolean; api?: TempNumbersApi }>()
const api = props.api ?? createTempNumbersApi()
const { t } = useI18n()

const pending = ref<TempNumberMapping[]>([])
const failed = ref(false)
const busyId = ref<number | null>(null)
/** Counts every load; an answer for an older number is dropped. */
let loadSeq = 0

async function load() {
  const seq = ++loadSeq
  try {
    const rows = await api.pending(props.permanentNumber)
    if (seq !== loadSeq) return
    pending.value = rows
    failed.value = false
  } catch {
    if (seq !== loadSeq) return
    pending.value = []
    failed.value = true
  }
}

async function reissued(row: TempNumberMapping) {
  busyId.value = row.id
  failed.value = false
  try {
    await api.markReissued(row.id)
    await load()
  } catch {
    failed.value = true
  } finally {
    busyId.value = null
  }
}

onMounted(load)
watch(() => props.permanentNumber, load)
</script>

<template>
  <div v-if="pending.length > 0 || failed" data-test="temp-number-banner">
    <v-alert
      v-for="row in pending"
      :key="row.id"
      type="warning"
      density="compact"
      class="mb-2"
      data-test="temp-number"
    >
      <span>{{
        t('tempNumber.registeredOffline', {
          temp: row.tempNumber,
          permanent: row.permanentNumber,
        })
      }}</span>
      <template v-if="canReissue" #append>
        <v-btn
          size="small"
          variant="text"
          :loading="busyId === row.id"
          data-test="reissued"
          @click="reissued(row)"
          >{{ t('tempNumber.reissued') }}</v-btn
        >
      </template>
    </v-alert>
    <v-alert v-if="failed" type="error" density="compact" class="mb-2" data-test="error">{{
      t('tempNumber.error')
    }}</v-alert>
  </div>
</template>
