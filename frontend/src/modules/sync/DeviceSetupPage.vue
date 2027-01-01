<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError } from '../../core/http/apiError'
import { openDb } from '../../core/offline/db'
import { device, loadDevice, saveDevice } from '../../core/offline/device'
import { createDeviceApi, type DeviceApi } from './deviceApi'

const props = defineProps<{ api?: DeviceApi }>()
const api = props.api ?? createDeviceApi()
const { t, te } = useI18n()

const shortName = ref('')
const department = ref('')
const wardMain = ref(false)
const busy = ref(false)
const errorKey = ref<string | null>(null)
const loaded = ref(false)
const justSetUp = ref(false)
const persistRefused = ref(false)

onMounted(async () => {
  try {
    await loadDevice()
  } catch {
    errorKey.value = 'offline.device.storageFailed'
  }
  loaded.value = true
})

function serverErrorKey(error: ApiRequestError) {
  if (error.status === 409) return 'offline.device.nameTaken'
  if (error.status === 404) return 'offline.device.apiOff'
  return te(error.apiError.messageKey) ? error.apiError.messageKey : 'error.unknown'
}

/** Without persistent storage the browser may delete waiting entries when the disk is full. */
async function askToPersist() {
  try {
    return await navigator.storage.persist()
  } catch {
    return false
  }
}

/** Browsers offer encryption and Web Locks only on HTTPS or localhost; without them nothing can be saved. */
const canSaveHere = () => Boolean(crypto.subtle && navigator.locks)

async function submit() {
  if (busy.value) return
  // Checked before the server gives away the name, which it never gives out again.
  if (!canSaveHere()) {
    errorKey.value = 'offline.device.storageFailed'
    return
  }
  busy.value = true
  errorKey.value = null
  const info = {
    shortName: shortName.value.trim().toUpperCase(),
    department: department.value.trim(),
    wardMain: wardMain.value,
  }
  try {
    await openDb() // before the server gives away the name, which it never gives out again
    const { credential } = await api.register(info)
    await saveDevice(info, credential)
    justSetUp.value = true
    persistRefused.value = !(await askToPersist())
  } catch (error) {
    errorKey.value =
      error instanceof ApiRequestError ? serverErrorKey(error) : 'offline.device.storageFailed'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div style="max-width: 480px">
    <h1 class="text-h5 mb-4">{{ t('offline.device.title') }}</h1>
    <v-alert v-if="errorKey" type="error" variant="tonal" class="mb-4" role="alert">
      {{ t(errorKey) }}
    </v-alert>
    <template v-if="device">
      <p class="mb-4">
        {{ t('offline.device.current', { name: device.shortName, department: device.department }) }}
      </p>
      <p v-if="device.wardMain" class="mb-4">{{ t('offline.device.wardMain') }}</p>
      <v-alert v-if="justSetUp" type="success" variant="tonal" class="mb-4">
        {{ t('offline.device.signInAgain') }}
      </v-alert>
      <v-alert v-if="persistRefused" type="warning" variant="tonal">
        {{ t('offline.device.persistRefused') }}
      </v-alert>
    </template>
    <v-form v-else-if="loaded" @submit.prevent="submit">
      <v-text-field
        v-model="shortName"
        :label="t('offline.device.shortName')"
        name="shortName"
        maxlength="20"
        autocomplete="off"
      />
      <v-text-field
        v-model="department"
        :label="t('offline.device.department')"
        name="department"
        :hint="wardMain ? t('offline.device.wardCode') : undefined"
        persistent-hint
        maxlength="50"
        autocomplete="off"
      />
      <v-checkbox v-model="wardMain" :label="t('offline.device.wardMain')" />
      <v-btn
        type="submit"
        color="primary"
        :loading="busy"
        :disabled="!shortName.trim() || !department.trim()"
      >
        {{ t('offline.device.submit') }}
      </v-btn>
    </v-form>
  </div>
</template>
