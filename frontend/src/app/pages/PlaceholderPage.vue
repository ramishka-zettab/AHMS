<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'

// Stands in for a module's screen until that module is built; the route and its permission already work.
const { t } = useI18n()
const route = useRoute()
const title = computed(() => t(String(route.meta.titleKey)))
</script>

<template>
  <h1 class="text-h4 mb-2">{{ title }}</h1>
  <p>{{ t('placeholder.body') }}</p>
</template>
