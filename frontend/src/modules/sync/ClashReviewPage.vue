<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError } from '../../core/http/apiError'
import { formatDateTime } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import {
  CONFLICT_PAGE_SIZE,
  CONFLICT_STATUSES,
  REFERENCE_MAX_LENGTH,
  createConflictsApi,
  type Conflict,
  type ConflictStatus,
  type ConflictsApi,
  type Resolution,
} from './conflictsApi'
import HeldEntries from './HeldEntries.vue'
import type { HeldApi } from './heldApi'

const props = defineProps<{ api?: ConflictsApi; heldApi?: HeldApi }>()
const api = props.api ?? createConflictsApi()
const { t, te, locale } = useI18n()

const status = ref<ConflictStatus>('OPEN')
const pageIndex = ref(0)
const totalPages = ref(0)
const rows = ref<Conflict[]>([])
const selected = ref<Conflict | null>(null)
const taken = ref<string[]>([])
const reference = ref('')
const error = ref<string | null>(null)
const busy = ref(false)

/** Counts every load and every selection; an answer for an older request is dropped. */
let loadSeq = 0
let openSeq = 0

const isRecord = computed(() => selected.value?.kind === 'RECORD')
/** An open clash is decided against the record now; a resolved one shows what clashed. */
const comparesNow = computed(
  () => selected.value?.status === 'OPEN' && selected.value.currentValues !== null,
)
/** Only the fields the device sent: what it did not send it did not change. */
const fields = computed(() => {
  const clash = selected.value
  const device = clash?.deviceValues
  if (!clash || !device) return []
  const server = (comparesNow.value ? clash.currentValues : clash.serverValues) ?? {}
  return Object.keys(device).map((key) => ({
    key,
    device: device[key] ?? '',
    server: server[key] ?? '',
    differs: (device[key] ?? null) !== (server[key] ?? null),
  }))
})

const fieldLabel = (key: string) => (te(`clashes.field.${key}`) ? t(`clashes.field.${key}`) : key)
const entityLabel = (clash: Conflict) =>
  clash.label ??
  `${te(`clashes.entity.${clash.entity}`) ? t(`clashes.entity.${clash.entity}`) : clash.entity} #${clash.entityId}`
const when = (value: string) => formatDateTime(value, locale.value as LocaleCode)

function errorText(e: unknown): string {
  if (!(e instanceof ApiRequestError)) return t('error.unknown')
  if (e.status === 403) return t('error.http.403')
  if (e.status === 409) return t('clashes.changed')
  if (e.status === 400) return t('clashes.refused')
  if (e.apiError.code === 'NETWORK_ERROR') return t('error.network')
  return t('error.unknown')
}

async function load() {
  const seq = ++loadSeq
  try {
    const result = await api.list(status.value, pageIndex.value, CONFLICT_PAGE_SIZE)
    if (seq !== loadSeq) return
    rows.value = result.items
    totalPages.value = result.totalPages
  } catch (e) {
    if (seq !== loadSeq) return
    error.value = errorText(e)
  }
}

async function open(id: number) {
  const seq = ++openSeq
  taken.value = []
  reference.value = ''
  try {
    const clash = await api.get(id)
    if (seq !== openSeq) return
    selected.value = clash
  } catch (e) {
    if (seq !== openSeq) return
    selected.value = null
    error.value = errorText(e)
  }
}

function select(id: number) {
  error.value = null
  void open(id)
}

function close() {
  openSeq++
  selected.value = null
}

function changePage(delta: number) {
  pageIndex.value += delta
  close()
  void load()
}

watch(status, () => {
  pageIndex.value = 0
  error.value = null
  close()
  void load()
})

/** Sends one decision. When the record changed meanwhile, the list and the comparison are read again. */
async function decide(resolution: Resolution) {
  const clash = selected.value
  if (busy.value || !clash) return
  busy.value = true
  error.value = null
  try {
    await api.resolve(clash.id, resolution)
    close()
    await load()
  } catch (e) {
    error.value = errorText(e)
    if (e instanceof ApiRequestError && e.status === 409) {
      await load()
      await open(clash.id)
    }
  } finally {
    busy.value = false
  }
}

const version = () => selected.value?.currentVersion ?? undefined
const keep = (choice: 'KEEP_SERVER' | 'KEEP_DEVICE') => decide({ choice, serverVersion: version() })
const merge = () =>
  decide({ choice: 'MERGE', deviceFields: [...taken.value], serverVersion: version() })
const correct = () => decide({ choice: 'CORRECTED', correctionRef: reference.value.trim() })

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('clashes.title') }}</h1>
  <p class="mb-4">{{ t('clashes.intro') }}</p>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ error }}</v-alert>

  <v-btn-toggle v-model="status" mandatory color="primary" class="mb-4" density="comfortable">
    <v-btn v-for="s in CONFLICT_STATUSES" :key="s" :value="s" :data-test="`status-${s}`">{{
      t(`clashes.status.${s}`)
    }}</v-btn>
  </v-btn-toggle>

  <p v-if="rows.length === 0" class="mb-4" data-test="empty">{{ t('clashes.empty') }}</p>
  <v-table v-else density="compact" class="mb-4" data-test="list">
    <thead>
      <tr>
        <th>{{ t('clashes.record') }}</th>
        <th>{{ t('clashes.kindLabel') }}</th>
        <th>{{ t('clashes.computer') }}</th>
        <th>{{ t('clashes.when') }}</th>
      </tr>
    </thead>
    <tbody>
      <tr
        v-for="clash in rows"
        :key="clash.id"
        :class="{ 'bg-grey-lighten-4': clash.id === selected?.id }"
        data-test="row"
        style="cursor: pointer"
        @click="select(clash.id)"
      >
        <td>
          <button type="button" class="text-decoration-underline">{{ entityLabel(clash) }}</button>
        </td>
        <td>{{ t(`clashes.kind.${clash.kind}`) }}</td>
        <td>{{ clash.deviceId }}</td>
        <td>{{ when(clash.eventAt) }}</td>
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
      >{{ t('clashes.previous') }}</v-btn
    >
    <span class="mx-2">{{ pageIndex + 1 }} / {{ totalPages }}</span>
    <v-btn
      size="small"
      variant="text"
      :disabled="pageIndex + 1 >= totalPages"
      data-test="next"
      @click="changePage(1)"
      >{{ t('clashes.next') }}</v-btn
    >
  </div>

  <section v-if="selected" data-test="detail">
    <h2 class="text-h6 mb-2">{{ entityLabel(selected) }}</h2>
    <p v-if="selected.valuesHidden" data-test="hidden">{{ t('clashes.hidden') }}</p>
    <template v-else>
      <v-table density="compact" class="mb-4" data-test="compare">
        <thead>
          <tr>
            <th />
            <th>{{ t('clashes.uploaded', { device: selected.deviceId }) }}</th>
            <th>{{ t(comparesNow ? 'clashes.onServer' : 'clashes.atClash') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="field in fields" :key="field.key">
            <th>{{ fieldLabel(field.key) }}</th>
            <td :class="{ 'font-weight-bold': field.differs }">
              <v-checkbox
                v-if="isRecord && selected.status === 'OPEN' && field.differs"
                v-model="taken"
                :value="field.key"
                :label="field.device || t('clashes.blank')"
                :data-test="`take-${field.key}`"
                density="compact"
                hide-details
              />
              <span v-else>{{ field.device }}</span>
            </td>
            <td :class="{ 'font-weight-bold': field.differs }">{{ field.server }}</td>
          </tr>
        </tbody>
      </v-table>

      <p v-if="selected.status === 'RESOLVED'" data-test="resolved">
        {{ t(`clashes.resolution.${selected.resolution}`) }} {{ selected.correctionRef }}
      </p>
      <div v-else-if="isRecord">
        <p class="text-caption mb-2">{{ t('clashes.mergeHint') }}</p>
        <v-btn
          color="primary"
          class="mr-2 mb-2"
          :disabled="busy"
          data-test="keep-device"
          @click="keep('KEEP_DEVICE')"
          >{{ t('clashes.keepDevice') }}</v-btn
        >
        <v-btn
          color="primary"
          class="mr-2 mb-2"
          :disabled="busy"
          data-test="keep-server"
          @click="keep('KEEP_SERVER')"
          >{{ t('clashes.keepServer') }}</v-btn
        >
        <v-btn
          variant="outlined"
          class="mb-2"
          :disabled="busy || taken.length === 0"
          data-test="merge"
          @click="merge"
          >{{ t('clashes.merge') }}</v-btn
        >
      </div>
      <div v-else>
        <p class="mb-2">{{ t('clashes.correctionHint') }}</p>
        <v-text-field
          v-model="reference"
          :label="t('clashes.reference')"
          :maxlength="REFERENCE_MAX_LENGTH"
          data-test="reference"
        />
        <v-btn
          color="primary"
          :disabled="busy || reference.trim() === ''"
          data-test="correct"
          @click="correct"
          >{{ t('clashes.correct') }}</v-btn
        >
      </div>
    </template>
  </section>

  <HeldEntries :api="heldApi" @decided="load" />
</template>
