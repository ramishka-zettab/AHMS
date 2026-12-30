<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { Allergy, AllergyStatus } from './api'

// Active allergies as typed, or whether there are none known or none recorded.
defineProps<{ status: AllergyStatus; allergies: Allergy[] }>()
const { t } = useI18n()
</script>

<template>
  <v-chip v-if="status === 'NONE_KNOWN'">{{ t('patients.allergyNone') }}</v-chip>
  <v-chip v-else-if="status === 'NOT_RECORDED' || !allergies.length" color="warning">{{
    t('patients.allergyNotRecorded')
  }}</v-chip>
  <v-chip v-for="(a, i) in allergies" :key="i" color="error">
    {{ [a.substance, a.reaction].filter(Boolean).join(': ') }}
  </v-chip>
</template>
