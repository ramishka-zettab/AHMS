<script setup lang="ts">
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('notFound.title') }}</h1>
  <v-btn :to="{ name: 'home' }" color="primary">{{ t('notFound.back') }}</v-btn>
</template>
