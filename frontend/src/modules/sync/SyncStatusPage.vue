<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, NETWORK_ERROR } from '../../core/http/apiError'
import { isLocaleCode } from '../../core/i18n'
import { formatDateTime, formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { createSyncStatusApi, type SyncDevice, type SyncStatusApi } from './syncStatusApi'

// What the server knows about syncing. This computer's waiting changes and last upload need the local
// store (AHMS-156) and are not here yet.
const props = defineProps<{ api?: SyncStatusApi }>()
const api = props.api ?? createSyncStatusApi()
const { t, locale } = useI18n()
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

watch(online, load)
onMounted(load)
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
