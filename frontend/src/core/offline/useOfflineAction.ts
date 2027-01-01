import { computed, onMounted, ref } from 'vue'
import { useAuthStore } from '../auth/authStore'
import { device, loadDevice } from './device'
import { addEntry } from './outbox'
import { kickUpload } from './uploadService'
import { useOnline } from '../useOnline'
import { openUserId } from './vault'

/** What the hospital's answer to Q3 allows without a connection, per action. */
export type OfflineMode = 'OFFLINE_OK' | 'WARD_MAIN_ONLY' | 'NEEDS_CONNECTION'
export type BlockedReason =
  'NEEDS_CONNECTION' | 'WARD_MAIN_ONLY' | 'COMPUTER_NOT_SET_UP' | 'STORE_LOCKED'

export interface OfflineAction<P, R> {
  mode: OfflineMode
  entity: string
  /** The sync change type the server knows. */
  type: string
  /** WARD_MAIN_ONLY: the code of the ward it is for. Without it, any ward main computer counts as the ward's. */
  ward?: () => string
  /** The direct call, for when the action is not queued. An action that is always queued needs none. */
  send?: (payload: P) => Promise<R>
}

/**
 * Whether this computer is the main computer of the ward: set up as one, with the ward's code as its department (Q30).
 * The server applies the same rule to what it uploads.
 */
export const isMainOf = (wardCode: string) =>
  device.value?.wardMain === true &&
  device.value.department.trim().toLowerCase() === wardCode.trim().toLowerCase()

export type Saved = { saved: true; entryId: number }

export function useOfflineAction<P, R = never>(action: OfflineAction<P, R>) {
  const auth = useAuthStore()
  const online = useOnline()
  const busy = ref(false)
  onMounted(() => void loadDevice())

  const queued = () =>
    action.mode === 'OFFLINE_OK' ||
    (action.mode === 'WARD_MAIN_ONLY' &&
      (action.ward ? isMainOf(action.ward()) : device.value?.wardMain === true))

  function reason(connected: boolean): BlockedReason | null {
    if (queued()) {
      if (!device.value) return 'COMPUTER_NOT_SET_UP'
      return auth.locked || openUserId.value !== auth.user?.id ? 'STORE_LOCKED' : null
    }
    if (connected) return null
    return action.mode === 'WARD_MAIN_ONLY' ? 'WARD_MAIN_ONLY' : 'NEEDS_CONNECTION'
  }

  const blockedReason = computed(() => reason(online.value))
  const allowed = computed(() => blockedReason.value === null)

  /** Undefined when nothing was done: blocked, or already busy. */
  async function run(payload: P): Promise<Saved | R | undefined> {
    if (busy.value) return undefined
    busy.value = true
    try {
      await loadDevice()
      if (reason(navigator.onLine)) return undefined
      if (!queued()) return await action.send!(payload)
      const entry = await addEntry({ entity: action.entity, type: action.type, payload })
      kickUpload()
      return { saved: true, entryId: entry.seq }
    } finally {
      busy.value = false
    }
  }

  return { allowed, blockedReason, busy, run }
}
