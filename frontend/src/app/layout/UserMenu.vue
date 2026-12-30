<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'

const { t } = useI18n()
const auth = useAuthStore()

async function signOut() {
  await auth.logout()
}
</script>

<template>
  <v-menu>
    <template #activator="{ props }">
      <v-btn v-bind="props" variant="text" class="user-menu">
        {{ auth.user?.displayName ?? t('shell.userMenu') }}
      </v-btn>
    </template>
    <v-list>
      <v-list-item
        v-if="auth.user"
        disabled
        :title="auth.user.roles.map((role) => role.name).join(', ')"
      />
      <v-list-item
        class="change-password"
        :title="t('auth.change.title')"
        :to="{ name: 'change-password' }"
      />
      <v-list-item class="sign-out" :title="t('auth.signOut')" @click="signOut" />
    </v-list>
  </v-menu>
</template>
