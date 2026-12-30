/**
 * A copy of a waiting entry that only the server can open (AHMS-273), made with the public key from the upload
 * policy. The format is that of `sync/SealedCopy.java` (docs/modules/sync-device.md): a new AES-256-GCM key per copy,
 * wrapped with RSA-OAEP, and the computer, number, key and author bound in as additional data.
 */

/** The server's public key: base64 SPKI, named by `id`. */
export interface RecoveryKey {
  id: string
  publicKey: string
}

/** As the upload sends it; every part but `keyId` is standard base64. */
export interface SealedCopy {
  keyId: string
  wrappedKey: string
  iv: string
  data: string
}

/** What a copy belongs to. A copy sent for anything else does not open. */
export interface CopyBinding {
  deviceId: string
  seq: number
  idempotencyKey: string
  authorId: string
}

export interface CopyContent {
  type: string
  /** JSON text, put in unchanged: the server compares its hash when the author uploads the entry. */
  payload: string
  eventAt: string
  enteredAt: string
  previousSeq: number
}

const BINDING_FORMAT = 'ahms.offline-copy.v1'
const IV_BYTES = 12
const LENGTH_BYTES = 4

const text = (value: string) => new TextEncoder().encode(value)
const base64 = (bytes: ArrayBuffer | Uint8Array) =>
  btoa(Array.from(new Uint8Array(bytes), (byte) => String.fromCharCode(byte)).join(''))
const unbase64 = (value: string) => Uint8Array.from(atob(value), (c) => c.charCodeAt(0))

/** Five fields, each as its UTF-8 byte length (4 bytes, big-endian) followed by the bytes. */
function additionalData({ deviceId, seq, idempotencyKey, authorId }: CopyBinding) {
  const parts = [BINDING_FORMAT, deviceId, String(seq), idempotencyKey, authorId].map(text)
  const size = parts.reduce((sum, part) => sum + LENGTH_BYTES + part.length, 0)
  const out = new Uint8Array(size)
  const view = new DataView(out.buffer)
  let at = 0
  for (const part of parts) {
    view.setUint32(at, part.length)
    out.set(part, at + LENGTH_BYTES)
    at += LENGTH_BYTES + part.length
  }
  return out
}

export async function sealCopy(
  recoveryKey: RecoveryKey,
  binding: CopyBinding,
  { type, payload, eventAt, enteredAt, previousSeq }: CopyContent,
): Promise<SealedCopy> {
  const publicKey = await crypto.subtle.importKey(
    'spki',
    unbase64(recoveryKey.publicKey),
    { name: 'RSA-OAEP', hash: 'SHA-256' },
    false,
    ['wrapKey'],
  )
  // Extractable only so that it can be wrapped; it is not kept after this.
  const dataKey = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, true, [
    'encrypt',
  ])
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES))
  const plain =
    `{"type":${JSON.stringify(type)},"payload":${payload},"eventAt":${JSON.stringify(eventAt)},` +
    `"enteredAt":${JSON.stringify(enteredAt)},"previousSeq":${previousSeq}}`
  const data = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv, additionalData: additionalData(binding) },
    dataKey,
    text(plain),
  )
  const wrappedKey = await crypto.subtle.wrapKey('raw', dataKey, publicKey, { name: 'RSA-OAEP' })
  return {
    keyId: recoveryKey.id,
    wrappedKey: base64(wrappedKey),
    iv: base64(iv),
    data: base64(data),
  }
}
