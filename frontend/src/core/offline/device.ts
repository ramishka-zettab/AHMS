import { shallowRef } from 'vue'
import { decryptJson, encryptJson, type Sealed } from './crypto'
import { hasStore, request, transaction } from './db'

/** What this computer was registered as (`POST /api/v1/devices`). */
export interface DeviceInfo {
  shortName: string
  department: string
  wardMain: boolean
}

export interface DeviceRow extends DeviceInfo {
  /** The last upload number given to an outbox entry. */
  lastSeq: number
  lastUploadAt?: string
  /** `offline.upload_warning` as last fetched, so the warning also works offline (AHMS-31). */
  warnAfterHours?: number
  credential: Sealed
  /** Non-extractable, but in the same profile: weak (ADR-0002), accepted while the server ignores the credential. */
  credentialKey: CryptoKey
}

export const DEVICE_KEY = 'this'
const CREDENTIAL_PLACE = ['device', DEVICE_KEY]

/** The registration of this computer as last read, or null when it is not set up. */
export const device = shallowRef<DeviceInfo | null>(null)

export const readDeviceRow = (tx: IDBTransaction) =>
  request(tx.objectStore('device').get(DEVICE_KEY)) as Promise<DeviceRow | undefined>

export async function loadDevice(): Promise<DeviceInfo | null> {
  const row = hasStore() ? await transaction(['device'], 'readonly', readDeviceRow) : undefined
  device.value = row
    ? { shortName: row.shortName, department: row.department, wardMain: row.wardMain }
    : null
  return device.value
}

export const isRegistered = async () => (await loadDevice()) !== null

/** Stores a new registration. Refuses to replace one: the server counts upload numbers per computer name. */
export async function saveDevice(info: DeviceInfo, credential: string): Promise<void> {
  const credentialKey = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, [
    'encrypt',
    'decrypt',
  ])
  const row: DeviceRow = {
    shortName: info.shortName,
    department: info.department,
    wardMain: info.wardMain,
    lastSeq: 0,
    credential: await encryptJson(credentialKey, credential, CREDENTIAL_PLACE),
    credentialKey,
  }
  await transaction(['device'], 'readwrite', (tx) => {
    tx.objectStore('device').add(row, DEVICE_KEY)
  })
  await loadDevice()
}

export const saveWarnAfterHours = (warnAfterHours: number) =>
  transaction(['device'], 'readwrite', async (tx) => {
    const row = await readDeviceRow(tx)
    if (row) tx.objectStore('device').put({ ...row, warnAfterHours }, DEVICE_KEY)
  })

export async function readCredential(): Promise<string | null> {
  const row = await transaction(['device'], 'readonly', readDeviceRow)
  return row ? decryptJson<string>(row.credentialKey, row.credential, CREDENTIAL_PLACE) : null
}
