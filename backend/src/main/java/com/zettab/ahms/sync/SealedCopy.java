package com.zettab.ahms.sync;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * A copy of a waiting offline entry that only the server can open (AHMS-273). The computer encrypts the entry with a new
 * random AES-256-GCM key and wraps that key with the server's RSA-OAEP public key (SHA-256 for the hash and for MGF1,
 * empty label). All parts but {@code keyId} are standard base64.
 *
 * @param keyId      the id of the public key that wrapped the data key, from the upload policy
 * @param wrappedKey the 32 raw bytes of the data key, wrapped
 * @param iv         the 12 byte GCM nonce
 * @param data       the ciphertext followed by the 128 bit tag, as Web Crypto returns it
 */
public record SealedCopy(String keyId, String wrappedKey, String iv, String data) {

    /**
     * What a copy belongs to. It is the GCM additional authenticated data, so a copy sent for another computer, number,
     * key or author does not open.
     * <p>
     * Encoding: these five strings in this order, each as its UTF-8 byte length (4 bytes, big-endian) followed by the
     * UTF-8 bytes: {@code "ahms.offline-copy.v1"}, {@code deviceId}, {@code seq} in decimal without sign or leading
     * zeros, {@code idempotencyKey}, {@code authorId}.
     *
     * @param deviceId       the computer's short name
     * @param seq            the computer's number for the entry
     * @param idempotencyKey the entry's key
     * @param authorId       the id of the user who entered it ({@code enteredBy} of the upload)
     */
    public record Binding(String deviceId, long seq, String idempotencyKey, String authorId) {

        private static final String FORMAT = "ahms.offline-copy.v1";

        byte[] additionalData() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (String field : new String[] {FORMAT, deviceId, Long.toString(seq), idempotencyKey, authorId}) {
                byte[] bytes = field.getBytes(UTF_8);
                out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                out.writeBytes(bytes);
            }
            return out.toByteArray();
        }
    }
}
