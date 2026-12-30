<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { errorKey as formErrorKey } from '../../modules/settings/formatError'

/** The server's upper limit; the shortest length is a setting that only the server knows. */
const MAX_PASSWORD = 200

const { t, te } = useI18n()
const auth = useAuthStore()

const current = ref('')
const password = ref('')
const repeat = ref('')
const busy = ref(false)
const done = ref(false)
const errorKey = ref<string | null>(null)
const fieldKeys = ref<Record<string, string>>({})

const mismatch = computed(() => repeat.value !== '' && repeat.value !== password.value)
const ready = computed(
  () => current.value !== '' && password.value !== '' && password.value === repeat.value,
)
const errorsFor = (field: string) => {
  const key = fieldKeys.value[field]
  return key ? [t(key)] : []
}

async function submit() {
  if (busy.value || !ready.value) return
  busy.value = true
  done.value = false
  errorKey.value = null
  fieldKeys.value = {}
  try {
    await auth.changePassword(current.value, password.value)
    current.value = ''
    password.value = ''
    repeat.value = ''
    done.value = true
  } catch (error) {
    const fields = error instanceof ApiRequestError ? error.apiError.fieldErrors : []
    for (const issue of fields) {
      fieldKeys.value[issue.field] = te(issue.messageKey) ? issue.messageKey : 'validation.invalid'
    }
    if (!fields.length) errorKey.value = formErrorKey(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <v-container style="max-width: 420px">
    <h1 class="text-h5 mb-4">{{ t('auth.change.title') }}</h1>
    <v-alert v-if="done" type="success" variant="tonal" class="mb-4" role="status">
      {{ t('auth.change.done') }}
    </v-alert>
    <v-form @submit.prevent="submit">
      <v-text-field
        v-model="current"
        :label="t('auth.change.current')"
        :error-messages="errorsFor('currentPassword')"
        :maxlength="MAX_PASSWORD"
        name="currentPassword"
        type="password"
        autocomplete="current-password"
        autofocus
        required
        @update:model-value="delete fieldKeys.currentPassword"
      />
      <v-text-field
        v-model="password"
        :label="t('auth.reset.newPassword')"
        :error-messages="errorsFor('newPassword')"
        :maxlength="MAX_PASSWORD"
        name="newPassword"
        type="password"
        autocomplete="new-password"
        required
        @update:model-value="delete fieldKeys.newPassword"
      />
      <v-text-field
        v-model="repeat"
        :label="t('auth.reset.repeat')"
        :error-messages="mismatch ? [t('auth.reset.mismatch')] : []"
        :maxlength="MAX_PASSWORD"
        name="repeatPassword"
        type="password"
        autocomplete="new-password"
        required
      />
      <v-alert v-if="errorKey" type="error" variant="tonal" class="mb-4" role="alert">
        {{ t(errorKey) }}
      </v-alert>
      <v-btn type="submit" color="primary" block :loading="busy" :disabled="!ready">
        {{ t('auth.change.submit') }}
      </v-btn>
    </v-form>
  </v-container>
</template>
