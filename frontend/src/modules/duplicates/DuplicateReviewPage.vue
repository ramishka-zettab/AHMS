<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { createDuplicatesApi, type DuplicatesApi } from './api'
import { duplicateErrorKey, isConflict } from './formatError'
import {
  DUPLICATE_STATUSES,
  QUEUE_PAGE_SIZE,
  REASON_MAX_LENGTH,
  REASON_MIN_LENGTH,
  type DuplicateFlag,
  type DuplicatePatient,
  type DuplicateStatus,
} from './types'

const props = defineProps<{ api?: DuplicatesApi }>()
const api = props.api ?? createDuplicatesApi()
const { t, te } = useI18n()

/** The record fields shown side by side, in order. */
const COMPARE_FIELDS = [
  'pid',
  'firstName',
  'lastName',
  'dateOfBirth',
  'sexCode',
  'mobile',
  'nic',
  'cityCode',
  'status',
] as const
type CompareField = (typeof COMPARE_FIELDS)[number]

const status = ref<DuplicateStatus>('OPEN')
const pageIndex = ref(0)
const totalPages = ref(0)
const rows = ref<DuplicateFlag[]>([])
const selectedId = ref<number | null>(null)
const reason = ref('')
const primaryId = ref<number | null>(null)
const error = ref<string | null>(null)
const busy = ref(false)

/** Counts every load; an answer for an older request is dropped. */
let loadSeq = 0

const selected = computed(() => rows.value.find((r) => r.id === selectedId.value) ?? null)
const trimmedReason = computed(() => reason.value.trim())
const canNotDuplicate = computed(
  () =>
    !busy.value &&
    trimmedReason.value.length >= REASON_MIN_LENGTH &&
    trimmedReason.value.length <= REASON_MAX_LENGTH,
)
const canConfirm = computed(() => !busy.value && primaryId.value !== null)
const primaryPid = computed(() => {
  const flag = selected.value
  if (!flag) return ''
  return [flag.patient, flag.candidate].find((p) => p.id === flag.primaryPatientId)?.pid ?? ''
})

const errorText = (e: unknown) => t(duplicateErrorKey(e))
const fullName = (p: DuplicatePatient) => `${p.firstName} ${p.lastName}`
const reasonLabel = (key: string) =>
  te(`duplicates.reason.${key}`) ? t(`duplicates.reason.${key}`) : key
const cell = (p: DuplicatePatient, field: CompareField) => p[field] ?? ''
const matches = (flag: DuplicateFlag, field: CompareField) => {
  const value = flag.patient[field]
  return value !== null && value !== '' && value === flag.candidate[field]
}

async function load() {
  const seq = ++loadSeq
  try {
    const result = await api.list(status.value, pageIndex.value, QUEUE_PAGE_SIZE)
    if (seq !== loadSeq) return
    rows.value = result.items
    totalPages.value = result.totalPages
    error.value = null
  } catch (e) {
    if (seq !== loadSeq) return
    error.value = errorText(e)
  }
}

function select(flag: DuplicateFlag) {
  selectedId.value = flag.id
  reason.value = ''
  primaryId.value = null
}

function changePage(delta: number) {
  pageIndex.value += delta
  selectedId.value = null
  void load()
}

watch(status, () => {
  pageIndex.value = 0
  selectedId.value = null
  void load()
})

/** Runs one decision; the queue is reloaded afterwards, and also after a conflict (someone else decided first). */
async function decide(action: () => Promise<unknown>) {
  if (busy.value) return
  busy.value = true
  error.value = null
  try {
    await action()
    selectedId.value = null
    await load()
  } catch (e) {
    const message = errorText(e)
    if (isConflict(e)) {
      selectedId.value = null
      await load()
    }
    error.value = message
  } finally {
    busy.value = false
  }
}

const notDuplicate = (flag: DuplicateFlag) =>
  decide(() => api.notDuplicate(flag.id, trimmedReason.value))
const confirmDuplicate = (flag: DuplicateFlag) =>
  decide(() => api.confirm(flag.id, primaryId.value as number))
const undo = (flag: DuplicateFlag) => decide(() => api.undo(flag.id))

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('duplicates.title') }}</h1>
  <p class="mb-4">{{ t('duplicates.intro') }}</p>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>

  <v-btn-toggle v-model="status" mandatory color="primary" class="mb-4" density="comfortable">
    <v-btn v-for="s in DUPLICATE_STATUSES" :key="s" :value="s" :data-test="`status-${s}`">{{
      t(`duplicates.status.${s}`)
    }}</v-btn>
  </v-btn-toggle>

  <p v-if="rows.length === 0" class="mb-4" data-test="empty">{{ t('duplicates.empty') }}</p>
  <v-table v-else density="compact" class="mb-4" data-test="queue">
    <thead>
      <tr>
        <th>{{ t('duplicates.score') }}</th>
        <th>{{ t('duplicates.recordA') }}</th>
        <th>{{ t('duplicates.recordB') }}</th>
        <th>{{ t('duplicates.reasons') }}</th>
      </tr>
    </thead>
    <tbody>
      <tr
        v-for="flag in rows"
        :key="flag.id"
        :class="{ 'bg-grey-lighten-4': flag.id === selectedId }"
        style="cursor: pointer"
        data-test="row"
        @click="select(flag)"
      >
        <td>{{ flag.score }}</td>
        <td>
          <strong>{{ flag.patient.pid }}</strong> {{ fullName(flag.patient) }}
        </td>
        <td>
          <strong>{{ flag.candidate.pid }}</strong> {{ fullName(flag.candidate) }}
        </td>
        <td>{{ flag.reasons.map(reasonLabel).join(', ') }}</td>
      </tr>
    </tbody>
  </v-table>
  <div v-if="totalPages > 1" class="mb-4">
    <v-btn
      size="small"
      variant="text"
      :disabled="pageIndex === 0"
      data-test="prev"
      @click="changePage(-1)"
      >{{ t('duplicates.previous') }}</v-btn
    >
    <span class="mx-2">{{ pageIndex + 1 }} / {{ totalPages }}</span>
    <v-btn
      size="small"
      variant="text"
      :disabled="pageIndex + 1 >= totalPages"
      data-test="next"
      @click="changePage(1)"
      >{{ t('duplicates.next') }}</v-btn
    >
  </div>

  <section v-if="selected" data-test="detail">
    <h2 class="text-h6 mb-2">{{ t('duplicates.compare') }}</h2>
    <v-table density="compact" class="mb-2" data-test="compare">
      <thead>
        <tr>
          <th />
          <th>{{ t('duplicates.recordA') }}</th>
          <th>{{ t('duplicates.recordB') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="field in COMPARE_FIELDS" :key="field">
          <th>{{ t(`duplicates.field.${field}`) }}</th>
          <td :class="{ 'font-weight-bold': matches(selected, field) }">
            {{ cell(selected.patient, field) }}
          </td>
          <td :class="{ 'font-weight-bold': matches(selected, field) }">
            {{ cell(selected.candidate, field) }}
            <v-chip
              v-if="matches(selected, field)"
              size="x-small"
              class="ml-2"
              :data-test="`match-${field}`"
              >{{ t('duplicates.same') }}</v-chip
            >
          </td>
        </tr>
      </tbody>
    </v-table>
    <p class="text-caption mb-4" data-test="link-note">{{ t('duplicates.linkNote') }}</p>

    <div v-if="selected.status === 'OPEN'" data-test="decide">
      <v-textarea
        v-model="reason"
        :label="t('duplicates.reasonLabel')"
        :hint="t('duplicates.reasonHint', { min: REASON_MIN_LENGTH })"
        persistent-hint
        :maxlength="REASON_MAX_LENGTH"
        rows="2"
        class="mb-2"
        data-test="reason"
      />
      <v-btn
        color="primary"
        :disabled="!canNotDuplicate"
        data-test="not-duplicate"
        @click="notDuplicate(selected)"
        >{{ t('duplicates.notDuplicate') }}</v-btn
      >
      <v-radio-group v-model="primaryId" :label="t('duplicates.primaryLabel')" class="mt-6">
        <v-radio
          :value="selected.patient.id"
          :label="`${selected.patient.pid} ${fullName(selected.patient)}`"
          data-test="primary-patient"
        />
        <v-radio
          :value="selected.candidate.id"
          :label="`${selected.candidate.pid} ${fullName(selected.candidate)}`"
          data-test="primary-candidate"
        />
      </v-radio-group>
      <v-btn
        color="primary"
        :disabled="!canConfirm"
        data-test="confirm"
        @click="confirmDuplicate(selected)"
        >{{ t('duplicates.confirm') }}</v-btn
      >
    </div>

    <div v-else data-test="decision">
      <p v-if="selected.status === 'CONFIRMED'">
        {{ t('duplicates.confirmedPrimary', { pid: primaryPid }) }}
      </p>
      <p v-else>{{ t('duplicates.notDuplicateReason', { reason: selected.decisionReason }) }}</p>
      <p v-if="selected.decidedBy" class="text-caption">
        {{ t('duplicates.decidedBy', { user: selected.decidedBy }) }}
      </p>
      <v-btn
        variant="outlined"
        class="mt-2"
        :disabled="busy"
        data-test="undo"
        @click="undo(selected)"
        >{{ t('duplicates.undo') }}</v-btn
      >
    </div>
  </section>
</template>
