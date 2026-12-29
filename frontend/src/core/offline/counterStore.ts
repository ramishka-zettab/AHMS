import { request, transaction } from './db'
import type { CounterStore } from './tempNumber'

/** The counter behind temporary numbers, kept on disk so a number is not used again after a restart. */
export function createIdbCounterStore(): CounterStore {
  return {
    next: (key) =>
      transaction(['counters'], 'readwrite', async (tx) => {
        const counters = tx.objectStore('counters')
        const value = (((await request(counters.get(key))) as number | undefined) ?? 0) + 1
        counters.put(value, key)
        return value
      }),
  }
}
