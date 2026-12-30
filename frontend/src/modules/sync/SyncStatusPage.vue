<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, NETWORK_ERROR } from '../../core/http/apiError'
import { isLocaleCode } from '../../core/i18n'
import { formatDateTime, formatNumber } from '../../core/i18n/formats'
import { localStatus, refreshLocalStatus } from '../../core/offline/localStatus'
import { listEntries, readEntry, type EntryHeader } from '../../core/offline/outbox'
import { uploadState } from '../../core/offline/uploader'
import { openUserId } from '../../core/offline/vault'
import { useOnline } from '../../core/useOnline'
import { createSyncStatusApi, type SyncDevice, type SyncStatusApi } from './syncStatusApi'

// This computer's queue, from its local store, and what the server knows about syncing.
const props = defineProps<{ api?: SyncStatusApi }>()
const api = props.api ?? createSyncStatusApi()
const { t, te, locale } = useI18n()
const auth = useAuthStore()
const online = useOnline()

const devices = ref<SyncDevice[] | null>(null)
const clashes = ref<number | null>(null)
const errors = ref<string[]>([])

const language = () => (isLocaleCode(locale.value) ? locale.value : 'en')

function errorKey(error: unknown): string {
  if (!(error instanceof ApiRequestError)) return 'error.unknown'
  if (error.status === 403) return 'error.http.403'
  return error.apiError.code === NETWORK_ERROR.code ? 'error.network' : 'error.unknown'
}

async function load() {
  if (!online.value) return
  errors.value = []
  const fail = (error: unknown) => {
    const key = errorKey(error)
    if (!errors.value.includes(key)) errors.value.push(key)
  }
  await Promise.all([
    auth.has('settings.edit') && api.devices().then((list) => (devices.value = list), fail),
    auth.has('conflict.resolve') && api.openClashes().then((n) => (clashes.value = n), fail),
  ])
}

// The type of each of the signed-in user's own changes, by number. Another user's cannot be read.
const types = ref<Record<number, string>>({})
async function readTypes() {
  const userId = openUserId.value
  const found: Record<number, string> = {}
  for (const row of localStatus.registered ? await listEntries() : []) {
    if (row.userId !== userId || row.status === 'UPLOADED') continue
    // Unreadable after the store's key was replaced: the row is still listed, without a type.
    await readEntry(row).then(
      (entry) => (found[entry.seq] = entry.type),
      () => {},
    )
  }
  types.value = found
}

function changeName(entry: EntryHeader): string {
  if (entry.userId !== auth.user?.id) return t('syncStatus.otherUser')
  const type = types.value[entry.seq]
  if (!type) return '—'
  const key = `syncStatus.changeType.${type.replace('.', '_')}`
  return te(key) ? t(key) : type
}

function stateText(entry: EntryHeader): string {
  if (entry.code === 'REFUSED_BY_REVIEW') return t('syncStatus.changeState.REFUSED_BY_REVIEW')
  if (entry.status === 'PENDING' && entry.held) return t('syncStatus.changeState.HELD')
  return t(`syncStatus.changeState.${entry.status}`, { code: entry.code ?? '' })
}

const dateTime = (value: string) => formatDateTime(value, language())

watch(online, load)
watch(() => [localStatus.entries, openUserId.value], readTypes)
onMounted(load)
onMounted(() => refreshLocalStatus().catch(() => {}))
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('menu.sync') }}</h1>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('syncStatus.offline')
  }}</v-alert>
  <v-alert v-if="errors.length" type="error" class="mb-4" data-test="error">
    <p v-for="key in errors" :key="key">{{ t(key) }}</p>
  </v-alert>

  <v-card class="pa-4 mb-4" data-test="connection">
    <h2 class="text-h6">{{ t('syncStatus.thisComputer') }}</h2>
    <p>{{ online ? t('shell.online') : t('shell.offline') }}</p>
  </v-card>

  <v-card class="pa-4 mb-4" data-test="queue">
    <h2 class="text-h6 mb-2">{{ t('syncStatus.queue') }}</h2>
    <p v-if="!localStatus.registered">{{ t('syncStatus.notSetUp') }}</p>
    <template v-else>
      <p>
        {{
          t('syncStatus.waitingCount', {
            count: formatNumber(localStatus.pending, language()),
          })
        }}
        <v-chip
          v-if="localStatus.overdue"
          color="warning"
          size="small"
          variant="flat"
          class="ml-2"
          >{{ t('syncStatus.overdue') }}</v-chip
        >
      </p>
      <p data-test="last-upload">
        {{ t('syncStatus.lastUpload') }}:
        {{ localStatus.lastUploadAt ? dateTime(localStatus.lastUploadAt) : t('syncStatus.never') }}
      </p>
      <p v-if="uploadState.status === 'uploading'">{{ t('syncStatus.stateUploading') }}</p>
      <p v-else-if="uploadState.status === 'waiting'">
        {{ t('syncStatus.waitingFor', { user: uploadState.waitingFor ?? '—' }) }}
      </p>
      <p v-else-if="uploadState.status === 'attention'">{{ t('syncStatus.needsAttention') }}</p>
      <p v-if="localStatus.entries.length === 0">{{ t('syncStatus.noChanges') }}</p>
      <v-table v-else density="compact" class="mt-2">
        <thead>
          <tr>
            <th scope="col">{{ t('syncStatus.number') }}</th>
            <th scope="col">{{ t('syncStatus.change') }}</th>
            <th scope="col">{{ t('syncStatus.saved') }}</th>
            <th scope="col">{{ t('syncStatus.status') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="entry in localStatus.entries"
            :key="entry.seq"
            :data-test="`change-${entry.seq}`"
          >
            <td>{{ entry.seq }}</td>
            <td>{{ changeName(entry) }}</td>
            <td>{{ entry.savedAt ? dateTime(entry.savedAt) : '—' }}</td>
            <td>{{ stateText(entry) }}</td>
          </tr>
        </tbody>
      </v-table>
    </template>
  </v-card>

  <v-card v-if="auth.has('conflict.resolve')" class="pa-4 mb-4" data-test="clashes">
    <h2 class="text-h6">{{ t('menu.clashes') }}</h2>
    <p class="text-h5 mb-2" data-test="clash-count">
      {{ clashes === null ? '—' : formatNumber(clashes, language()) }}
    </p>
    <v-btn :to="{ name: 'clashes' }" variant="outlined">{{ t('syncStatus.review') }}</v-btn>
  </v-card>

  <v-card v-if="auth.has('settings.edit')" class="pa-4" data-test="devices">
    <h2 class="text-h6 mb-2">{{ t('syncStatus.computers') }}</h2>
    <p v-if="devices?.length === 0">{{ t('syncStatus.noComputers') }}</p>
    <v-table v-else-if="devices" density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('syncStatus.name') }}</th>
          <th scope="col">{{ t('syncStatus.department') }}</th>
          <th scope="col">{{ t('syncStatus.status') }}</th>
          <th scope="col">{{ t('syncStatus.lastUpload') }}</th>
          <th scope="col">{{ t('syncStatus.uploadCheck') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="device in devices" :key="device.id" :data-test="`device-${device.shortName}`">
          <td>
            {{ device.shortName }}
            <v-chip v-if="device.wardMain" size="x-small" class="ml-2">{{
              t('syncStatus.wardMain')
            }}</v-chip>
          </td>
          <td>{{ device.department }}</td>
          <td>{{ t(`syncStatus.deviceStatus.${device.status}`) }}</td>
          <td>
            {{
              device.lastUploadAt
                ? formatDateTime(device.lastUploadAt, language())
                : t('syncStatus.never')
            }}
          </td>
          <td>
            <v-chip
              v-if="device.warning !== 'NONE'"
              :color="device.warning === 'ALERT' ? 'error' : 'warning'"
              size="small"
              variant="flat"
              >{{ t(`syncStatus.warning.${device.warning}`) }}</v-chip
            >
            <template v-else>{{ t('syncStatus.warning.NONE') }}</template>
          </td>
        </tr>
      </tbody>
    </v-table>
  </v-card>
</template>
