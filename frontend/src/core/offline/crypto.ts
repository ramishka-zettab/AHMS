/**
 * Encryption for the local store (AHMS-156), Web Crypto only. A user's data is encrypted with their own random
 * AES-GCM key, which is stored only wrapped by a key derived from their password.
 */

/** PBKDF2-SHA-256 rounds for new keys. Each vault stores its own count, so this can be raised later. */
export const KDF_ITERATIONS = 600_000
const SALT_BYTES = 16
const IV_BYTES = 12
const FORMAT_VERSION = 1

export class WrongPasswordError extends Error {
  constructor() {
    super('The password does not open this store')
    this.name = 'WrongPasswordError'
  }
}

/** One encrypted value as it lies on disk. */
export interface Sealed {
  v: number
  iv: Uint8Array<ArrayBuffer>
  data: Uint8Array<ArrayBuffer>
}

export const newSalt = () => crypto.getRandomValues(new Uint8Array(SALT_BYTES))

export async function deriveWrappingKey(
  password: string,
  salt: Uint8Array<ArrayBuffer>,
  iterations: number,
): Promise<CryptoKey> {
  const material = await crypto.subtle.importKey(
    'raw',
    new TextEncoder().encode(password),
    'PBKDF2',
    false,
    ['deriveKey'],
  )
  return crypto.subtle.deriveKey(
    { name: 'PBKDF2', hash: 'SHA-256', salt, iterations },
    material,
    { name: 'AES-GCM', length: 256 },
    false,
    ['wrapKey', 'unwrapKey'],
  )
}

/** Extractable only so that it can be wrapped; what is kept in use comes from {@link unwrapDataKey}. */
export const generateDataKey = () =>
  crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, true, ['encrypt', 'decrypt'])

/** Where the value lies (store and key) is authenticated, so a row cannot be moved to another one. */
function gcm(iv: Uint8Array<ArrayBuffer>, version: number, place: readonly (string | number)[]) {
  const additionalData = new TextEncoder().encode(JSON.stringify([version, ...place]))
  return { name: 'AES-GCM', iv, additionalData }
}

const newIv = () => crypto.getRandomValues(new Uint8Array(IV_BYTES))

export async function wrapDataKey(
  dataKey: CryptoKey,
  wrappingKey: CryptoKey,
  place: readonly (string | number)[],
): Promise<Sealed> {
  const iv = newIv()
  const data = await crypto.subtle.wrapKey(
    'raw',
    dataKey,
    wrappingKey,
    gcm(iv, FORMAT_VERSION, place),
  )
  return { v: FORMAT_VERSION, iv, data: new Uint8Array(data) }
}

export async function unwrapDataKey(
  wrapped: Sealed,
  wrappingKey: CryptoKey,
  place: readonly (string | number)[],
  extractable = false,
): Promise<CryptoKey> {
  try {
    return await crypto.subtle.unwrapKey(
      'raw',
      wrapped.data,
      wrappingKey,
      gcm(wrapped.iv, wrapped.v, place),
      { name: 'AES-GCM' },
      extractable,
      ['encrypt', 'decrypt'],
    )
  } catch {
    throw new WrongPasswordError()
  }
}

export async function encryptJson(
  key: CryptoKey,
  value: unknown,
  place: readonly (string | number)[],
): Promise<Sealed> {
  const iv = newIv()
  const plain = new TextEncoder().encode(JSON.stringify(value))
  const data = await crypto.subtle.encrypt(gcm(iv, FORMAT_VERSION, place), key, plain)
  return { v: FORMAT_VERSION, iv, data: new Uint8Array(data) }
}

export async function decryptJson<T>(
  key: CryptoKey,
  sealed: Sealed,
  place: readonly (string | number)[],
): Promise<T> {
  const plain = await crypto.subtle.decrypt(gcm(sealed.iv, sealed.v, place), key, sealed.data)
  return JSON.parse(new TextDecoder().decode(plain)) as T
}
