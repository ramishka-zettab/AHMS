import { computed, onBeforeUnmount, onMounted, watch } from 'vue'
import { sendChanges, sessionUserId } from './uploadApi'
import { createUploader } from './uploader'
import { openUserId } from './vault'

/** The app's one uploader. It retries by itself; these calls say there may be new reason to upload. */
const uploader = createUploader({
  send: sendChanges,
  session: sessionUserId,
  online: () => navigator.onLine,
})

export const kickUpload = () => void uploader.run()

/** Uploads after sign-in and unlock, and when the connection returns. Saving calls {@link kickUpload} itself. */
export function useUploadTriggers() {
  const ready = computed(() => openUserId.value !== null && openUserId.value === sessionUserId())
  watch(ready, (now) => now && kickUpload(), { immediate: true })
  onMounted(() => window.addEventListener('online', kickUpload))
  onBeforeUnmount(() => window.removeEventListener('online', kickUpload))
}
