import { onBeforeUnmount, onMounted } from 'vue'
import { REFRESH_MS } from './types'

/** Runs `load` now and then every REFRESH_MS while the screen is open. */
export function usePolling(load: () => Promise<void>) {
  let handle: ReturnType<typeof setInterval> | undefined
  onMounted(() => {
    void load()
    handle = setInterval(() => void load(), REFRESH_MS)
  })
  onBeforeUnmount(() => clearInterval(handle))
}
