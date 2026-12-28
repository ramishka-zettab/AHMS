<script setup lang="ts">
import { useRoute } from 'vue-router'
import AppShell from './layout/AppShell.vue'

const route = useRoute()
</script>

<template>
  <v-app v-if="route.meta.public || route.meta.fullScreen">
    <v-main><router-view /></v-main>
  </v-app>
  <AppShell v-else />
</template>
