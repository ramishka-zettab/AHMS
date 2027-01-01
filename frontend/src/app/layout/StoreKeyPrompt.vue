<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { WrongPasswordError } from '../../core/offline/crypto'
import {
  closeVault,
  HandOverNeededError,
  needsPreviousPassword,
  PendingEntriesError,
  replaceVault,
  rewrapVault,
} from '../../core/offline/vault'

// Shown when the password was changed elsewhere: what is saved here still opens with the previous one.
const { t } = useI18n()
const auth = useAuthStore()
const previous = ref('')
const busy = ref(false)
const errorKey = ref<string | null>(null)
/** Forgotten, but entries are waiting that only the previous password can read. */
const kept = ref(false)
/** Forgotten, and the waiting entries can be sent for approval: the user is asked before they are. */
const handOver = ref(false)

watch(needsPreviousPassword, () => {
  previous.value = ''
  errorKey.value = null
  kept.value = false
  handOver.value = false
})

async function attempt(work: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  errorKey.value = null
  try {
    await work()
    await auth.cacheProfile()
  } catch (error) {
    if (error instanceof PendingEntriesError) kept.value = true
    else if (error instanceof HandOverNeededError) handOver.value = true
    else if (error instanceof WrongPasswordError) errorKey.value = 'offline.keyPrompt.wrong'
    else errorKey.value = 'error.unknown'
  } finally {
    busy.value = false
  }
}

const submit = () => attempt(() => rewrapVault(previous.value))
const forgot = () => attempt(() => replaceVault(handOver.value))
</script>

<template>
  <v-dialog :model-value="needsPreviousPassword && !auth.locked" persistent max-width="440">
    <v-card class="store-key-prompt pa-4">
      <v-form @submit.prevent="submit">
        <h2 class="text-h6 mb-2">{{ t('offline.keyPrompt.title') }}</h2>
        <p class="mb-4">{{ t('offline.keyPrompt.body') }}</p>
        <v-alert v-if="kept" type="warning" variant="tonal" class="mb-4" role="alert">
          {{ t('offline.keyPrompt.kept') }}
        </v-alert>
        <v-alert v-else-if="handOver" type="warning" variant="tonal" class="mb-4" role="alert">
          {{ t('offline.keyPrompt.handOver') }}
        </v-alert>
        <v-text-field
          v-model="previous"
          :label="t('offline.keyPrompt.previous')"
          name="previousPassword"
          type="password"
          autocomplete="off"
          autofocus
        />
        <v-alert v-if="errorKey" type="error" variant="tonal" class="mb-4" role="alert">
          {{ t(errorKey) }}
        </v-alert>
        <v-btn type="submit" color="primary" block :loading="busy" :disabled="!previous">
          {{ t('offline.keyPrompt.submit') }}
        </v-btn>
        <v-btn variant="text" block class="mt-2 forgot" :disabled="busy" @click="forgot">
          {{ t(handOver ? 'offline.keyPrompt.sendForApproval' : 'offline.keyPrompt.forgot') }}
        </v-btn>
        <v-btn variant="text" block class="not-now" @click="closeVault">
          {{ t('offline.keyPrompt.notNow') }}
        </v-btn>
      </v-form>
    </v-card>
  </v-dialog>
</template>
