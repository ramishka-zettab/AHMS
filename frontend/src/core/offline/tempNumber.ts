/**
 * Temporary numbers for work done offline (AHMS-25). A computer cannot ask the server for the next PID or receipt
 * number while offline, so it makes its own, `TMP-REC1-0001`: a prefix, the computer's registered short name (so two
 * computers never clash, conflict C5) and its own running count per document type. The server swaps each one for the
 * permanent number when the change is uploaded.
 *
 * The counter lives behind {@link CounterStore}. The in-memory store here is for tests; the local store that
 * survives a restart arrives with AHMS-156 and must implement the same interface.
 */

/** How one document type writes its temporary number. */
export interface TempNumberSpec {
  prefix: string
  width: number
}

/** Q8 default: a patient registered offline gets `TMP-<device>-0001`. */
export const PATIENT_TEMP_SPEC: TempNumberSpec = { prefix: 'TMP', width: 4 }

/** Same shape as the server's device short name: capital letters and digits, starting with a letter, up to 20. */
const DEVICE_NAME = /^[A-Z][A-Z0-9]{0,19}$/

function assertDevice(deviceShortName: string): void {
  if (!DEVICE_NAME.test(deviceShortName)) {
    throw new Error(
      'A device short name is 1 to 20 capital letters or digits, starting with a letter',
    )
  }
}

export function formatTempNumber(
  spec: TempNumberSpec,
  deviceShortName: string,
  counter: number,
): string {
  assertDevice(deviceShortName)
  if (!Number.isInteger(counter) || counter < 1) {
    throw new Error('The counter must be a whole number from 1')
  }
  return `${spec.prefix}-${deviceShortName}-${String(counter).padStart(spec.width, '0')}`
}

/** True for a number that {@link formatTempNumber} could have made for this document type. */
export function isTempNumber(spec: TempNumberSpec, value: string): boolean {
  return new RegExp(`^${spec.prefix}-[A-Z][A-Z0-9]{0,19}-\\d{${spec.width},}$`).test(value)
}

/** Hands out the next whole number for a key. Each call returns a different number, even when calls overlap. */
export interface CounterStore {
  next(key: string): Promise<number>
}

export function createMemoryCounterStore(start: Record<string, number> = {}): CounterStore {
  const counters = new Map(Object.entries(start))
  return {
    async next(key) {
      const value = (counters.get(key) ?? 0) + 1
      counters.set(key, value)
      return value
    },
  }
}

export function createTempNumberGenerator(deviceShortName: string, store: CounterStore) {
  assertDevice(deviceShortName)
  return {
    /** The next temporary number for a document type (the key the counter is kept under). */
    async next(docType: string, spec: TempNumberSpec): Promise<string> {
      return formatTempNumber(spec, deviceShortName, await store.next(docType))
    },
  }
}

export type TempNumberGenerator = ReturnType<typeof createTempNumberGenerator>
