<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../core/auth/authStore'
import AppShell from './layout/AppShell.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

// If an unlock brings back a different user, nothing of the previous one's screen may stay.
const shell = ref(0)
watch(
  () => auth.user?.id,
  async (id, previous) => {
    if (!id || !previous || id === previous || route.meta.public) return
    await router.replace('/')
    shell.value += 1
  },
)
</script>

<template>
  <v-app v-if="route.meta.public || route.meta.fullScreen">
    <v-main><router-view /></v-main>
  </v-app>
  <AppShell v-else :key="shell" />
</template>
