import { ref } from 'vue'
import type { SessionUser } from '../auth/session'
import {
  decryptJson,
  deriveWrappingKey,
  encryptJson,
  generateDataKey,
  KDF_ITERATIONS,
  newSalt,
  unwrapDataKey,
  wrapDataKey,
  WrongPasswordError,
  type Sealed,
} from './crypto'
import { request, transaction } from './db'
import { readDeviceRow } from './device'
import type { EntryRow } from './outbox'

/**
 * One data key per user (AHMS-156), stored only wrapped by a key from their password. The unwrapped key lives in
 * this module's memory and is dropped at lock and sign-out. The password itself is never kept.
 */
interface WrappedKey {
  salt: Uint8Array<ArrayBuffer>
  iterations: number
  key: Sealed
}
interface VaultRow extends WrappedKey {
  userId: string
  username: string
  /** Names the data key, so that a tab still holding a replaced one cannot save with it. */
  keyId: string
  /** Data keys replaced after a forgotten password: kept, because refused entries are readable only with them. */
  retired?: WrappedKey[]
  /** Who the server last said this user is, for signing in without it: encrypted with the data key. */
  profile?: Sealed
}
/** A wrapping key made from the current password, before it has a data key to wrap. */
type WrappingKey = Pick<VaultRow, 'salt' | 'iterations'> & { kek: CryptoKey }

export class StoreLockedError extends Error {
  constructor() {
    super('The local store is locked')
    this.name = 'StoreLockedError'
  }
}
export class PendingEntriesError extends Error {
  constructor() {
    super('Entries are still waiting to upload')
    this.name = 'PendingEntriesError'
  }
}

/** Entries are waiting whose copies can be sent for approval instead: the user has to agree first. */
export class HandOverNeededError extends Error {
  constructor() {
    super('Waiting entries would be sent for approval')
    this.name = 'HandOverNeededError'
  }
}

/** Whose store is open, or null. */
export const openUserId = ref<string | null>(null)
/** The password changed elsewhere: the store opens only with the previous one. */
export const needsPreviousPassword = ref(false)

let dataKey: { key: CryptoKey; keyId: string } | null = null
let waiting: (WrappingKey & { userId: string; username: string }) | null = null
// Closing bumps this, so an open that was still deriving its key cannot reopen a locked store.
let generation = 0

const place = (userId: string) => ['vaults', userId]
const profilePlace = (userId: string) => ['vaults', userId, 'profile']

export function closeVault(): void {
  generation += 1
  dataKey = null
  waiting = null
  openUserId.value = null
  needsPreviousPassword.value = false
}

export function requireVault(): { userId: string; key: CryptoKey; keyId: string } {
  if (!dataKey || !openUserId.value) throw new StoreLockedError()
  return { userId: openUserId.value, ...dataKey }
}

/**
 * Inside a transaction that includes `vaults`, before writing anything encrypted. Another tab may have replaced
 * the data key: what this one encrypts could then never be read, and an unreadable entry would block the queue.
 */
export async function assertCurrentKey(tx: IDBTransaction, userId: string, keyId: string) {
  const row = (await request(tx.objectStore('vaults').get(userId))) as VaultRow | undefined
  if (row?.keyId === keyId) return
  closeVault()
  throw new StoreLockedError()
}

const readRow = (userId: string) =>
  transaction(
    ['vaults'],
    'readonly',
    (tx) => request(tx.objectStore('vaults').get(userId)) as Promise<VaultRow | undefined>,
  )

export async function vaultUsername(userId: string): Promise<string | null> {
  return (await readRow(userId))?.username ?? null
}

async function newWrappingKey(password: string): Promise<WrappingKey> {
  const salt = newSalt()
  const iterations = KDF_ITERATIONS
  return { salt, iterations, kek: await deriveWrappingKey(password, salt, iterations) }
}

/** A new random data key, both wrapped (to store) and unexportable (to use). */
async function newDataKey(userId: string, username: string, wrapping: WrappingKey) {
  const { kek, salt, iterations } = wrapping
  const wrapped = await wrapDataKey(await generateDataKey(), kek, place(userId))
  const keyId = crypto.randomUUID()
  const row: VaultRow = { userId, username, keyId, salt, iterations, key: wrapped }
  return { row, key: await unwrapDataKey(wrapped, kek, place(userId)) }
}

function use(userId: string, key: CryptoKey, keyId: string) {
  dataKey = { key, keyId }
  waiting = null
  openUserId.value = userId
  needsPreviousPassword.value = false
}

/**
 * Opens the user's store with their password, creating it on first use. Call only after the server accepted the
 * password. 'cancelled' means the store was closed while this was running.
 */
export async function openVault(
  user: { id: string; username: string },
  password: string,
): Promise<'open' | 'previous-password-needed' | 'cancelled'> {
  closeVault()
  const mine = generation
  let row = await readRow(user.id)
  if (!row) {
    const made = await newDataKey(user.id, user.username, await newWrappingKey(password))
    try {
      await transaction(['vaults'], 'readwrite', (tx) => {
        tx.objectStore('vaults').add(made.row)
      })
      if (mine !== generation) return 'cancelled'
      use(user.id, made.key, made.row.keyId)
      return 'open'
    } catch (error) {
      row = await readRow(user.id) // another tab created it first
      if (!row) throw error
    }
  }
  try {
    const kek = await deriveWrappingKey(password, row.salt, row.iterations)
    const key = await unwrapDataKey(row.key, kek, place(user.id))
    if (mine !== generation) return 'cancelled'
    use(user.id, key, row.keyId)
    return 'open'
  } catch (error) {
    if (!(error instanceof WrongPasswordError)) throw error
    const wrapping = await newWrappingKey(password)
    if (mine !== generation) return 'cancelled'
    waiting = { ...wrapping, userId: user.id, username: user.username }
    needsPreviousPassword.value = true
    return 'previous-password-needed'
  }
}

/** Keeps the data key and wraps it with the new password. Throws {@link WrongPasswordError}. */
export async function rewrapVault(previousPassword: string): Promise<void> {
  const pending = waiting
  if (!pending) throw new StoreLockedError()
  const mine = generation
  const row = await readRow(pending.userId)
  if (!row) throw new StoreLockedError()
  const previous = await deriveWrappingKey(previousPassword, row.salt, row.iterations)
  const extractable = await unwrapDataKey(row.key, previous, place(row.userId), true)
  const wrapped = await wrapDataKey(extractable, pending.kek, place(row.userId))
  const key = await unwrapDataKey(wrapped, pending.kek, place(row.userId))
  if (mine !== generation) return
  const { salt, iterations } = pending
  await transaction(['vaults'], 'readwrite', (tx) => {
    tx.objectStore('vaults').put({ ...row, salt, iterations, key: wrapped } satisfies VaultRow)
  })
  if (mine === generation) use(row.userId, key, row.keyId)
}

/**
 * For the user's own password change, where both passwords are known: wraps the same data key with the new one, so
 * an open store stays open and nobody is asked for the previous password. Does nothing for a user without a store.
 * Throws {@link WrongPasswordError} when the store was still wrapped by an earlier password.
 */
export async function changeVaultPassword(
  userId: string,
  previousPassword: string,
  newPassword: string,
): Promise<void> {
  const row = await readRow(userId)
  if (!row) return
  const previous = await deriveWrappingKey(previousPassword, row.salt, row.iterations)
  const extractable = await unwrapDataKey(row.key, previous, place(userId), true)
  const { kek, salt, iterations } = await newWrappingKey(newPassword)
  const wrapped = await wrapDataKey(extractable, kek, place(userId))
  await transaction(['vaults'], 'readwrite', async (tx) => {
    const vaults = tx.objectStore('vaults')
    const current = (await request(vaults.get(userId))) as VaultRow | undefined
    // Another tab may have replaced the data key meanwhile; its row is not overwritten.
    if (current?.keyId === row.keyId) vaults.put({ ...current, salt, iterations, key: wrapped })
  })
}

/**
 * For a forgotten previous password: a new store, without the old records. Entries still waiting can then only go as
 * their sealed copies, for an administrator to approve (AHMS-273): the user has to agree with `handOver`
 * ({@link HandOverNeededError}), and it is refused while one of them has no copy the server is known to be able to
 * open, because only the old key can read it.
 */
export async function replaceVault(handOver = false): Promise<void> {
  const pending = waiting
  if (!pending) throw new StoreLockedError()
  const mine = generation
  const { row, key } = await newDataKey(pending.userId, pending.username, pending)
  await transaction(['vaults', 'records', 'outbox', 'device'], 'readwrite', async (tx) => {
    const vaults = tx.objectStore('vaults')
    const old = (await request(vaults.get(row.userId))) as VaultRow
    const outbox = tx.objectStore('outbox')
    const entries = ((await request(outbox.getAll())) as EntryRow[]).filter(
      (e) => e.userId === row.userId && e.status === 'PENDING',
    )
    if (entries.length) {
      const recoverable =
        (await readDeviceRow(tx))?.recoveryKey && entries.every((e) => e.copy && !e.unopenable)
      if (!recoverable) throw new PendingEntriesError()
      if (!handOver) throw new HandOverNeededError()
      for (const entry of entries) outbox.put({ ...entry, handOver: true })
    }
    tx.objectStore('records').delete(IDBKeyRange.bound([row.userId], [row.userId, []]))
    const { salt, iterations, key: wrapped } = old
    vaults.put({ ...row, retired: [...(old.retired ?? []), { salt, iterations, key: wrapped }] })
  })
  if (mine === generation) use(row.userId, key, row.keyId)
}

/** Keeps what the server says about the open user. Does nothing for anyone else, or while closed. */
export async function saveProfile(user: SessionUser): Promise<void> {
  if (!dataKey || openUserId.value !== user.id) return
  const { key, keyId } = dataKey
  const profile = await encryptJson(key, user, profilePlace(user.id))
  await transaction(['vaults'], 'readwrite', async (tx) => {
    const store = tx.objectStore('vaults')
    const row = (await request(store.get(user.id))) as VaultRow | undefined
    if (row?.keyId === keyId) store.put({ ...row, username: user.username, profile })
  })
}

/**
 * Opens a store without the server: the password is right when it unwraps the data key. Never creates one.
 * Returns the cached profile, or why nothing was opened.
 */
export async function openVaultOffline(
  who: { userId: string } | { username: string },
  password: string,
): Promise<SessionUser | 'unknown-user' | 'wrong-password' | 'cancelled'> {
  const mine = generation
  const rows = await transaction(
    ['vaults'],
    'readonly',
    (tx) => request(tx.objectStore('vaults').getAll()) as Promise<VaultRow[]>,
  )
  const known = rows.filter(
    (row) =>
      row.profile &&
      ('userId' in who
        ? row.userId === who.userId
        : row.username.toLowerCase() === who.username.toLowerCase()),
  )
  for (const row of known) {
    let key: CryptoKey
    try {
      const kek = await deriveWrappingKey(password, row.salt, row.iterations)
      key = await unwrapDataKey(row.key, kek, place(row.userId))
    } catch (error) {
      if (error instanceof WrongPasswordError) continue
      throw error
    }
    const user = await decryptJson<SessionUser>(key, row.profile!, profilePlace(row.userId))
    if (mine !== generation) return 'cancelled'
    closeVault()
    use(row.userId, key, row.keyId)
    return user
  }
  return known.length ? 'wrong-password' : 'unknown-user'
}
