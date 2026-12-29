<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { localStatus } from '../../core/offline/localStatus'

const { t } = useI18n()
</script>

<template>
  <v-alert v-if="localStatus.overdue" type="warning" class="mb-4" data-test="upload-overdue">
    {{ t('shell.uploadOverdue', { hours: localStatus.warnAfterHours }) }}
  </v-alert>
</template>
