<script setup lang="ts">
import { useI18n } from 'vue-i18n'

// Placeholder: the search is wired to patients (name, PID, phone, NIC) in AHMS-60.
const { t } = useI18n()
</script>

<template>
  <v-text-field
    class="global-search"
    :placeholder="t('shell.search')"
    :aria-label="t('shell.search')"
    density="compact"
    variant="outlined"
    hide-details
    disabled
    max-width="360"
  />
</template>
