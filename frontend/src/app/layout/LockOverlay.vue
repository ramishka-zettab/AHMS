<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { signInErrorKey } from '../../core/auth/signInError'

// Covers the whole screen after the idle timeout. The screen behind stays loaded, so unsaved work survives.
const { t, te } = useI18n()
const auth = useAuthStore()
const password = ref('')
const busy = ref(false)
const errorKey = ref<string | null>(null)
const BODY_KEYS = {
  idle: 'auth.lock.body',
  reload: 'auth.lock.reload',
  reconnect: 'auth.lock.reconnect',
  ended: 'auth.lock.ended',
}

// The screen behind stays loaded, so the browser's own print would still put it on paper.
const LOCKED_CLASS = 'ahms-locked'
watch(
  () => auth.locked,
  (locked) => document.body.classList.toggle(LOCKED_CLASS, locked),
  { immediate: true },
)
onBeforeUnmount(() => document.body.classList.remove(LOCKED_CLASS))

async function unlock() {
  if (busy.value) return
  busy.value = true
  errorKey.value = null
  try {
    await auth.unlock(password.value)
    password.value = ''
  } catch (error) {
    errorKey.value = signInErrorKey(error, te)
  } finally {
    busy.value = false
  }
}

async function signOut() {
  await auth.logout()
}
</script>

<template>
  <v-dialog :model-value="auth.locked" persistent fullscreen :scrim="'surface'" :opacity="1">
    <v-card class="lock-overlay d-flex flex-column align-center justify-center">
      <v-form style="width: 360px; max-width: 90vw" @submit.prevent="unlock">
        <h2 class="text-h5 mb-1">{{ t('auth.lock.title') }}</h2>
        <p class="mb-4">
          {{ t(BODY_KEYS[auth.lockReason], { name: auth.user?.displayName ?? '' }) }}
        </p>
        <v-text-field
          v-model="password"
          :label="t('auth.password')"
          name="password"
          type="password"
          autocomplete="current-password"
          autofocus
        />
        <v-alert v-if="errorKey" type="error" variant="tonal" class="mb-4" role="alert">
          {{ t(errorKey) }}
        </v-alert>
        <v-btn type="submit" color="primary" block :loading="busy" :disabled="!password">
          {{ t('auth.lock.unlock') }}
        </v-btn>
        <v-btn variant="text" block class="mt-2 lock-sign-out" @click="signOut">
          {{ t('auth.signOut') }}
        </v-btn>
      </v-form>
    </v-card>
  </v-dialog>
</template>

<style>
@media print {
  body.ahms-locked > * {
    display: none !important;
  }
}
</style>
