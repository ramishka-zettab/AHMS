import { ref } from 'vue'
import { hasStore } from './db'
import { loadDevice } from './device'
import { applyPulled, getRecord, type Pulled } from './localStore'
import { countPending } from './outbox'
import { openUserId } from './vault'

/** One page of `GET /api/v1/sync/changes` (docs/api/sync-pull.md). */
export interface PullPage {
  cursor: string
  reset: boolean
  hasMore: boolean
  window: { historyMonths: number | null; from: string | null }
  changes: { entity: string; id: number; changedAt: string; data: unknown }[]
  snapshots: {
    referenceData: unknown
    settings: unknown
    /** Lists a module keeps on computers, by name; null when this user may not hold it. */
    modules?: Record<string, unknown>
  } | null
}

/** One pull at a time per computer, also across tabs, so an older page never overwrites a newer one. */
const LOCK_NAME = 'ahms-pull'
/** Where the user's own cursor lies among their records. */
const CURSOR = ['sync', 'cursor'] as const

/** Goes up when pulled records have been stored, for screens that show them. */
export const pulledPages = ref(0)

export interface PullerOptions {
  fetch: (userId: string, deviceId: string, since?: string) => Promise<PullPage>
  /** The user with a server session and an unlocked screen, or null. */
  session: () => string | null
  online: () => boolean
}

function toStore(page: PullPage): Pulled {
  const records: Pulled['records'] = page.changes.map(({ entity, id, changedAt, data }) => ({
    entity,
    id: String(id),
    value: data,
    changedAt,
  }))
  if (page.snapshots) {
    const { referenceData, settings } = page.snapshots
    records.push({ entity: 'snapshot', id: 'referenceData', value: referenceData })
    records.push({ entity: 'snapshot', id: 'settings', value: settings })
    for (const [name, value] of Object.entries(page.snapshots.modules ?? {})) {
      records.push({ entity: 'snapshot', id: name, value })
    }
  }
  records.push({ entity: CURSOR[0], id: CURSOR[1], value: page.cursor })
  // Looking through all records for old ones is done once per pull, on its last page.
  return { records, reset: page.reset, dropBefore: page.hasMore ? null : page.window.from }
}

/** Fetches what others changed (AHMS-256). A failed pull is tried again at the next trigger. */
export function createPuller({ fetch, session, online }: PullerOptions) {
  let queued: Promise<void> | null = null

  async function drain() {
    const device = await loadDevice()
    const userId = session()
    if (!device || !userId || !online()) return
    // Stops when the store is no longer this user's, or they saved something not yet uploaded.
    const mayApply = async () =>
      (await countPending(userId)) === 0 && openUserId.value === userId && session() === userId
    let more = true
    while (more && (await mayApply())) {
      const since = await getRecord<string>(...CURSOR)
      const page = await fetch(userId, device.shortName, since)
      if (!(await mayApply())) return
      await applyPulled(toStore(page))
      pulledPages.value += 1
      more = page.hasMore
    }
  }

  /** A call during a run queues one more, so a change made meanwhile is not missed. */
  function run(): Promise<void> {
    if (!hasStore()) return Promise.resolve()
    queued ??= navigator.locks.request(LOCK_NAME, async () => {
      queued = null
      // Nothing is logged: an error here may carry patient data.
      await drain().catch(() => {})
    }) as Promise<void>
    return queued
  }

  return { run }
}
