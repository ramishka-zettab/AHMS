<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { useDisplay } from 'vuetify'
import { useAuthStore } from '../../core/auth/authStore'

const { t } = useI18n()
const auth = useAuthStore()
// A long name would take the patient search's room, so a narrow screen cuts it short.
const { smAndDown: narrow } = useDisplay()
const roleNames = computed(() => auth.user?.roles.map((role) => role.name).join(', '))

async function signOut() {
  await auth.logout()
}
</script>

<template>
  <v-menu>
    <template #activator="{ props }">
      <v-btn v-bind="props" variant="text" class="user-menu">
        <span :class="{ 'd-inline-block text-truncate user-name-short': narrow }">
          {{ auth.user?.displayName ?? t('shell.userMenu') }}
        </span>
      </v-btn>
    </template>
    <v-list>
      <v-list-item
        v-if="auth.user"
        disabled
        :title="narrow ? auth.user.displayName : roleNames"
        :subtitle="narrow ? roleNames : undefined"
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

<style scoped>
.user-name-short {
  max-width: 5rem;
}
</style>
