import { onBeforeUnmount, onMounted, watch } from 'vue'
import { saveWarnAfterHours } from './device'
import { localStatus, refreshLocalStatus } from './localStatus'
import { uploadState } from './uploader'
import { fetchWarnAfterHours } from './uploadPolicyApi'

/** Also catches changes made by another tab, and a change becoming overdue while nothing happens. */
const REFRESH_EVERY_MS = 60_000

/** Keeps {@link localStatus} current while the app shell is shown. */
export function useLocalStatusRefresh() {
  // A store that cannot be read leaves the last figures: saving itself reports that failure.
  const refresh = () => refreshLocalStatus().catch(() => {})

  async function fetchPolicy() {
    await refresh()
    if (!localStatus.registered || !navigator.onLine) return
    try {
      await saveWarnAfterHours(await fetchWarnAfterHours())
    } catch {
      return // The last value fetched stays.
    }
    await refresh()
  }

  watch(() => [uploadState.status, uploadState.pending, uploadState.lastUploadAt], refresh)

  let timer: ReturnType<typeof setInterval> | undefined
  onMounted(() => {
    void fetchPolicy()
    window.addEventListener('online', fetchPolicy)
    timer = setInterval(refresh, REFRESH_EVERY_MS)
  })
  onBeforeUnmount(() => {
    window.removeEventListener('online', fetchPolicy)
    clearInterval(timer)
  })
}
