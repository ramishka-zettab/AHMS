import { onBeforeUnmount, onMounted, watch } from 'vue'
import { ApiRequestError } from '../http/apiError'
import * as authApi from './authApi'
import { useAuthStore } from './authStore'

/** How long an offline session waits before asking the server again. */
export const PROBE_FIRST_MS = 15_000
const PROBE_MAX_MS = 5 * 60_000

/**
 * A refusal means a sign-in can reach the server, which always refuses this call. A success is someone else
 * answering, such as a captive portal.
 */
async function serverAnswers(): Promise<boolean> {
  try {
    await authApi.probe()
    return false
  } catch (error) {
    return error instanceof ApiRequestError && error.status > 0 && error.status < 500
  }
}

/**
 * During an offline session, locks the screen once the server answers, so that the password starts a server
 * session and the queue can upload. The browser's "online" alone says nothing about the server.
 */
export function useReconnect() {
  const auth = useAuthStore()
  let timer: ReturnType<typeof setTimeout> | undefined
  // Grows with each lock that did not end in a server session, so a server that answers the probe but not the
  // sign-in does not lock the screen over and over.
  let delay = PROBE_FIRST_MS

  const waiting = () => auth.offline && !auth.locked

  function schedule() {
    clearTimeout(timer)
    timer = setTimeout(() => void probe(), delay)
  }

  async function probe() {
    if (!waiting()) return
    const answered = await serverAnswers()
    if (!waiting()) return
    if (!answered) return schedule()
    auth.lock(false, 'reconnect')
    delay = Math.min(delay * 2, PROBE_MAX_MS)
  }

  watch(waiting, (now) => (now ? schedule() : clearTimeout(timer)), { immediate: true })
  watch(
    () => auth.offline,
    (offline) => {
      if (!offline) delay = PROBE_FIRST_MS
    },
  )
  const online = () => void probe()
  onMounted(() => window.addEventListener('online', online))
  onBeforeUnmount(() => {
    window.removeEventListener('online', online)
    clearTimeout(timer)
  })
}
