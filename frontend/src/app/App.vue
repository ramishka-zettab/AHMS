<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../core/auth/authStore'
import { useReconnect } from '../core/auth/reconnect'
import { useUploadTriggers } from '../core/offline/uploadService'
import AppShell from './layout/AppShell.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
useUploadTriggers()
useReconnect()

// A full-screen page has no app shell to lead back to sign-in when the session ends.
watch(
  () => auth.isSignedIn,
  (signedIn) => {
    if (!signedIn && route.meta.fullScreen) void router.push({ name: 'login' })
  },
)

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
