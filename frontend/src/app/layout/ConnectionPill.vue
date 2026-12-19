<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'

// Placeholder: shows only what the browser reports. The real state (queued changes,
// uploading, last upload) comes with the offline core in AHMS-31.
const { t } = useI18n()
const online = ref(navigator.onLine)
const update = () => (online.value = navigator.onLine)

onMounted(() => {
  window.addEventListener('online', update)
  window.addEventListener('offline', update)
})
onBeforeUnmount(() => {
  window.removeEventListener('online', update)
  window.removeEventListener('offline', update)
})
</script>

<template>
  <v-chip
    :color="online ? 'success' : 'warning'"
    size="small"
    variant="flat"
    class="connection-pill"
  >
    {{ online ? t('shell.online') : t('shell.offline') }}
  </v-chip>
</template>
