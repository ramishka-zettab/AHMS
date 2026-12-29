import { onBeforeUnmount, onMounted, watch } from 'vue'
import { useAuthStore } from '../auth/authStore'
import { saveWarnAfterHours } from './device'
import { localStatus, refreshLocalStatus } from './localStatus'
import { addedEntries } from './outbox'
import { uploadState } from './uploader'
import { fetchWarnAfterHours } from './uploadPolicyApi'

/** Also catches changes made by another tab, and a change becoming overdue while nothing happens. */
const REFRESH_EVERY_MS = 60_000

/** Keeps {@link localStatus} current while the app shell is shown. */
export function useLocalStatusRefresh() {
  const auth = useAuthStore()
  // A store that cannot be read leaves the last figures: saving itself reports that failure.
  const refresh = () => refreshLocalStatus().catch(() => {})

  async function fetchPolicy() {
    await refresh()
    // Never from a locked screen: nobody is there, and a request must not keep the session alive.
    if (!localStatus.registered || !navigator.onLine || auth.locked) return
    try {
      await saveWarnAfterHours(await fetchWarnAfterHours())
    } catch {
      return // The last value fetched stays.
    }
    await refresh()
  }

  // A failed first fetch is tried again; after that the value is read again at unlock and reconnect only.
  const tick = () => (localStatus.warnAfterHours === null ? fetchPolicy() : refresh())

  watch(
    () => [uploadState.status, uploadState.pending, uploadState.lastUploadAt, addedEntries.value],
    refresh,
  )
  watch(
    () => auth.locked,
    (locked) => !locked && fetchPolicy(),
  )

  let timer: ReturnType<typeof setInterval> | undefined
  onMounted(() => {
    void fetchPolicy()
    window.addEventListener('online', fetchPolicy)
    timer = setInterval(tick, REFRESH_EVERY_MS)
  })
  onBeforeUnmount(() => {
    window.removeEventListener('online', fetchPolicy)
    clearInterval(timer)
  })
}
