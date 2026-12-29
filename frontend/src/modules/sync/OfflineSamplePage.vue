<script setup lang="ts">
// Development only (not in production builds): a quick registration through the outbox, to try the offline path.
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createIdbCounterStore } from '../../core/offline/counterStore'
import { device, loadDevice } from '../../core/offline/device'
import { listRecords } from '../../core/offline/localStore'
import { listEntries, readEntry, type Entry } from '../../core/offline/outbox'
import { pulledPages } from '../../core/offline/pull'
import { createTempNumberGenerator, PATIENT_TEMP_SPEC } from '../../core/offline/tempNumber'
import { uploadState } from '../../core/offline/uploader'
import { useOfflineAction } from '../../core/offline/useOfflineAction'
import { openUserId } from '../../core/offline/vault'

/** Sample values for the fields this page does not ask for. */
const SAMPLE = { sexCode: 'FEMALE', ageYears: 40, language: 'EN', patientType: 'PAYING' }

const { t } = useI18n()
const action = useOfflineAction<unknown>({
  mode: 'OFFLINE_OK',
  entity: 'patient',
  type: 'patient.register',
})
const { allowed, blockedReason, busy } = action

const firstName = ref('')
const mobile = ref('')
const failed = ref(false)
const rows = ref<{ seq: number; tempNumber?: string; status: Entry['status'] }[]>([])
const pulled = ref<{ id: string; value: { firstName?: string } }[]>([])
let loadSeq = 0

async function refresh() {
  const seq = ++loadSeq
  const mine = (await listEntries()).filter((e) => e.userId === openUserId.value)
  const next = await Promise.all(mine.map((row) => toRow(row).catch(() => null)))
  const patients = await listRecords<{ firstName?: string }>('patient')
  if (seq !== loadSeq) return
  rows.value = next.filter((row) => row !== null)
  pulled.value = patients
}

/** Fails for a finished entry saved under a key that was replaced after a forgotten password. */
async function toRow(row: Awaited<ReturnType<typeof listEntries>>[number]) {
  const { payload, status } = await readEntry(row)
  const tempNumber = payload ? (JSON.parse(payload) as { tempNumber?: string }).tempNumber : ''
  return { seq: row.seq, tempNumber, status }
}

async function submit() {
  if (!allowed.value || busy.value || !device.value) return
  failed.value = false
  try {
    const numbers = createTempNumberGenerator(device.value.shortName, createIdbCounterStore())
    const tempNumber = await numbers.next('PATIENT', PATIENT_TEMP_SPEC)
    const saved = await action.run({
      tempNumber,
      quick: true,
      registration: {
        ...SAMPLE,
        firstName: firstName.value.trim(),
        mobile: mobile.value.trim(),
        privacyNotice: { signed: true, signedBy: 'PATIENT' },
      },
    })
    if (!saved) return
    firstName.value = ''
    mobile.value = ''
    await refresh()
  } catch {
    failed.value = true
  }
}

onMounted(() => void loadDevice())
watch(
  [openUserId, () => uploadState.pending, () => uploadState.status, pulledPages],
  () =>
    void refresh().catch(() => {
      rows.value = []
      pulled.value = []
    }),
  { immediate: true },
)
</script>

<template>
  <div style="max-width: 480px">
    <h1 class="text-h5 mb-4">{{ t('offline.sample.title') }}</h1>
    <v-alert v-if="blockedReason" type="warning" variant="tonal" class="mb-4">
      {{ t(`offline.blocked.${blockedReason}`) }}
    </v-alert>
    <v-alert v-if="failed" type="error" variant="tonal" class="mb-4" role="alert">
      {{ t('error.unknown') }}
    </v-alert>
    <v-form @submit.prevent="submit">
      <v-text-field
        v-model="firstName"
        :label="t('offline.sample.name')"
        name="firstName"
        autocomplete="off"
      />
      <v-text-field
        v-model="mobile"
        :label="t('offline.sample.mobile')"
        name="mobile"
        autocomplete="off"
      />
      <v-btn
        type="submit"
        color="primary"
        :loading="busy"
        :disabled="!allowed || !firstName.trim() || !mobile.trim()"
      >
        {{ t('offline.sample.save') }}
      </v-btn>
    </v-form>
    <v-list>
      <v-list-item
        v-for="row in rows"
        :key="row.seq"
        class="sample-entry"
        :title="`${row.seq} ${row.tempNumber ?? ''}`"
        :subtitle="t(`offline.sample.status.${row.status}`)"
      />
    </v-list>
    <v-list>
      <v-list-item
        v-for="patient in pulled"
        :key="patient.id"
        class="sample-patient"
        :title="patient.value.firstName"
      />
    </v-list>
  </div>
</template>
