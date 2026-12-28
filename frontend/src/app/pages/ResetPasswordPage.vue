<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import * as authApi from '../../core/auth/authApi'
import { useAuthStore } from '../../core/auth/authStore'
import { signInErrorKey } from '../../core/auth/signInError'
import { ApiRequestError } from '../../core/http/apiError'
import LanguageSwitcher from '../layout/LanguageSwitcher.vue'

const { t, te } = useI18n()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

// The one-time token is kept in memory only.
const token = ref<string | null>(null)
const password = ref('')
const repeat = ref('')
const busy = ref(false)
const done = ref(false)
const errorKey = ref<string | null>(null)
const passwordErrorKey = ref<string | null>(null)

const mismatch = computed(() => repeat.value !== '' && repeat.value !== password.value)
const passwordErrors = computed(() => (passwordErrorKey.value ? [t(passwordErrorKey.value)] : []))

// The token arrives in the fragment, which browsers never send to a server. It is taken out of the
// address bar and the history entry at once.
watch(
  () => route.hash,
  (hash) => {
    if (!hash) return
    token.value = new URLSearchParams(hash.slice(1)).get('token')
    done.value = false
    errorKey.value = null
    passwordErrorKey.value = null
    void router.replace({ path: route.path, query: route.query, hash: '' })
  },
  { immediate: true },
)

function showRefusal(error: unknown) {
  const fields = error instanceof ApiRequestError ? error.apiError.fieldErrors : []
  if (fields.some((issue) => issue.field === 'token')) {
    token.value = null
    return
  }
  const issue = fields.find((f) => f.field === 'newPassword')
  if (issue) {
    passwordErrorKey.value = te(issue.messageKey) ? issue.messageKey : 'validation.invalid'
  } else {
    errorKey.value = signInErrorKey(error, te)
  }
}

async function submit() {
  if (busy.value || !token.value || !password.value || password.value !== repeat.value) return
  busy.value = true
  errorKey.value = null
  passwordErrorKey.value = null
  try {
    await authApi.passwordReset(token.value, password.value)
    token.value = null
    password.value = ''
    repeat.value = ''
    done.value = true
    auth.clear() // the server has ended all of this user's sessions
  } catch (error) {
    showRefusal(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <v-container class="reset-page" style="max-width: 420px">
    <div class="d-flex justify-end mb-4"><LanguageSwitcher /></div>
    <h1 class="text-h5 mb-1">{{ t('app.name') }}</h1>
    <h2 class="text-h6 mb-4">{{ t('auth.reset.title') }}</h2>
    <v-alert v-if="done" type="success" variant="tonal" class="mb-4" role="status">
      {{ t('auth.reset.done') }}
    </v-alert>
    <v-form v-else-if="token" @submit.prevent="submit">
      <v-text-field
        v-model="password"
        :label="t('auth.reset.newPassword')"
        :error-messages="passwordErrors"
        name="newPassword"
        type="password"
        autocomplete="new-password"
        autofocus
        required
        @update:model-value="passwordErrorKey = null"
      />
      <v-text-field
        v-model="repeat"
        :label="t('auth.reset.repeat')"
        :error-messages="mismatch ? [t('auth.reset.mismatch')] : []"
        name="repeatPassword"
        type="password"
        autocomplete="new-password"
        required
      />
      <v-alert v-if="errorKey" type="error" variant="tonal" class="mb-4" role="alert">
        {{ t(errorKey) }}
      </v-alert>
      <v-btn
        type="submit"
        color="primary"
        block
        :loading="busy"
        :disabled="!password || password !== repeat"
      >
        {{ t('auth.reset.submit') }}
      </v-btn>
    </v-form>
    <v-alert v-else type="error" variant="tonal" class="mb-4" role="alert">
      {{ t('validation.ResetLinkInvalid') }}
    </v-alert>
    <v-btn
      v-if="done || !token"
      :to="{ name: 'login' }"
      color="primary"
      variant="text"
      block
      class="reset-sign-in"
    >
      {{ t('auth.signIn') }}
    </v-btn>
  </v-container>
</template>
