<script setup lang="ts">
import { useI18n } from 'vue-i18n'

// Placeholder: sign-in and the real user name arrive with AHMS-153.
const { t } = useI18n()
</script>

<template>
  <v-menu>
    <template #activator="{ props }">
      <v-btn v-bind="props" variant="text">{{ t('shell.userMenu') }}</v-btn>
    </template>
    <v-list>
      <v-list-item disabled :title="t('shell.signedOut')" />
    </v-list>
  </v-menu>
</template>
