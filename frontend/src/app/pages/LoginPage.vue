<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../../core/auth/authStore'
import { safeRedirect, signInErrorKey } from '../../core/auth/signInError'
import LanguageSwitcher from '../layout/LanguageSwitcher.vue'

const { t, te } = useI18n()
const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const username = ref('')
const password = ref('')
const busy = ref(false)
const errorKey = ref<string | null>(null)

async function submit() {
  if (busy.value) return
  busy.value = true
  errorKey.value = null
  try {
    await auth.login(username.value.trim(), password.value)
    password.value = ''
    await router.push(safeRedirect(route.query.redirect))
  } catch (error) {
    errorKey.value = signInErrorKey(error, te)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <v-container class="login-page" style="max-width: 420px">
    <div class="d-flex justify-end mb-4"><LanguageSwitcher /></div>
    <h1 class="text-h5 mb-1">{{ t('app.name') }}</h1>
    <h2 class="text-h6 mb-4">{{ t('auth.signIn') }}</h2>
    <v-form @submit.prevent="submit">
      <v-text-field
        v-model="username"
        :label="t('auth.username')"
        name="username"
        autocomplete="username"
        autofocus
        required
      />
      <v-text-field
        v-model="password"
        :label="t('auth.password')"
        name="password"
        type="password"
        autocomplete="current-password"
        required
      />
      <v-alert v-if="errorKey" type="error" variant="tonal" class="mb-4" role="alert">
        {{ t(errorKey) }}
      </v-alert>
      <v-btn type="submit" color="primary" block :loading="busy" :disabled="!username || !password">
        {{ t('auth.signIn') }}
      </v-btn>
      <p class="text-body-2 text-medium-emphasis mt-3">{{ t('auth.forgotPassword') }}</p>
    </v-form>
  </v-container>
</template>

<style scoped>
/* Vuetify cuts long field labels with "…"; the Tamil username label must be readable in full.
   Only the resting label wraps: a wrapped floating label would sit on the typed text. */
.login-page :deep(.v-field-label:not(.v-field-label--floating)) {
  white-space: normal;
}
</style>
