<script setup lang="ts">
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('noAccess.title') }}</h1>
  <p class="mb-4">{{ t('noAccess.body') }}</p>
  <v-btn :to="{ name: 'home' }" color="primary">{{ t('notFound.back') }}</v-btn>
</template>
