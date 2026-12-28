import { onBeforeUnmount, onMounted, watch } from 'vue'
import { REFRESH_MS } from './types'

/**
 * Runs `load` now and then every REFRESH_MS while the screen is open. Nothing is asked while `paused` answers
 * true, and `load` runs as soon as it stops doing so.
 */
export function usePolling(load: () => Promise<void>, paused: () => boolean = () => false) {
  let handle: ReturnType<typeof setInterval> | undefined
  const run = () => {
    if (!paused()) void load()
  }
  watch(paused, run)
  onMounted(() => {
    run()
    handle = setInterval(run, REFRESH_MS)
  })
  onBeforeUnmount(() => clearInterval(handle))
}
