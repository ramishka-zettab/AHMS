import { computed, onBeforeUnmount, onMounted, watch } from 'vue'
import { createPuller } from './pull'
import { fetchChanges, sendChanges, sessionUserId } from './uploadApi'
import { createUploader } from './uploader'
import { openUserId } from './vault'

const puller = createPuller({
  fetch: (userId, deviceId, since) => fetchChanges(userId, deviceId, since),
  session: sessionUserId,
  online: () => navigator.onLine,
})

/**
 * The app's one uploader. It retries by itself; these calls say there may be new reason to upload. What others
 * changed is pulled after every run, and the puller holds back while own entries are still waiting.
 */
const uploader = createUploader({
  send: sendChanges,
  session: sessionUserId,
  online: () => navigator.onLine,
  drained: () => void puller.run(),
})

export const kickUpload = () => void uploader.run()

/** Syncs after sign-in and unlock, and when the connection returns. Saving calls {@link kickUpload} itself. */
export function useUploadTriggers() {
  const ready = computed(() => openUserId.value !== null && openUserId.value === sessionUserId())
  watch(ready, (now) => now && kickUpload(), { immediate: true })
  onMounted(() => window.addEventListener('online', kickUpload))
  onBeforeUnmount(() => window.removeEventListener('online', kickUpload))
}
