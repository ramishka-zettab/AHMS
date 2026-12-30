package com.zettab.ahms.sync;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The server's keys for {@link SealedCopy} (AHMS-273): {@code OFFLINE_RECOVERY_KEY} seals and opens,
 * {@code OFFLINE_RECOVERY_OLD_KEYS} only open. Without a current key, computers are given none and make no copies.
 * No message or log line of this class holds any part of a key.
 */
@Component
public class RecoveryKeys {

    /**
     * The public half that computers seal with.
     *
     * @param id        names the key: the first 16 bytes of the SHA-256 of {@code publicKey}'s bytes, in hex
     * @param publicKey base64 of the X.509 SubjectPublicKeyInfo ("spki" in Web Crypto)
     */
    public record PublicKeyInfo(String id, String publicKey) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(RecoveryKeys.class);
    private static final int MODULUS_BITS = 3072;
    private static final int DATA_KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_ID_BYTES = 16;
    /** Given in full: Java's "OAEPWithSHA-256..." names use SHA-1 for MGF1, which Web Crypto does not. */
    private static final OAEPParameterSpec OAEP =
        new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);

    private final Map<String, RSAPrivateCrtKey> privateKeys = new HashMap<>();
    private final PublicKeyInfo current;

    RecoveryKeys(@Value("${ahms.sync.recovery.key:}") String key,
            @Value("${ahms.sync.recovery.old-keys:}") String oldKeys,
            @Value("${ahms.sync.device.api.enabled:false}") boolean deviceApiEnabled) {
        current = key.isBlank() ? null : add(key, "OFFLINE_RECOVERY_KEY");
        for (String old : oldKeys.split(",")) {
            if (!old.isBlank()) {
                add(old, "OFFLINE_RECOVERY_OLD_KEYS");
            }
        }
        if (current == null && deviceApiEnabled) {
            LOG.warn("OFFLINE_RECOVERY_KEY is not set: an offline entry whose author cannot upload it "
                + "cannot be recovered.");
        }
    }

    /** Empty when no current key is set. */
    public Optional<PublicKeyInfo> current() {
        return Optional.ofNullable(current);
    }

    /**
     * The entry inside a copy.
     *
     * @throws IllegalArgumentException when the copy was sealed with a key that is not set here, was changed, or does
     *                                  not belong to {@code binding}
     */
    public byte[] open(SealedCopy copy, SealedCopy.Binding binding) {
        RSAPrivateCrtKey key = privateKeys.get(copy.keyId());
        if (key == null) {
            throw new IllegalArgumentException("No recovery key with the id the copy was sealed with");
        }
        byte[] wrappedKey = decode(copy.wrappedKey());
        byte[] iv = decode(copy.iv());
        byte[] data = decode(copy.data());
        if (iv.length != IV_BYTES) {
            throw cannotOpen();
        }
        try {
            Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPPadding");
            rsa.init(Cipher.DECRYPT_MODE, key, OAEP);
            byte[] dataKey = rsa.doFinal(wrappedKey);
            if (dataKey.length != DATA_KEY_BYTES) {
                throw cannotOpen();
            }
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dataKey, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            aes.updateAAD(binding.additionalData());
            return aes.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw cannotOpen();
        }
    }

    private static byte[] decode(String base64) {
        if (base64 == null) {
            throw cannotOpen();
        }
        try {
            return Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw cannotOpen();
        }
    }

    private static IllegalArgumentException cannotOpen() {
        return new IllegalArgumentException("The sealed copy cannot be opened");
    }

    /** The cause is dropped on purpose: a parser's message may quote what it could not read. */
    private PublicKeyInfo add(String base64, String setting) {
        IllegalStateException malformed = new IllegalStateException(
            setting + " must hold base64 PKCS#8 RSA private keys of " + MODULUS_BITS + " bits, each on one line");
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            if (!(factory.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64.strip())))
                    instanceof RSAPrivateCrtKey key) || key.getModulus().bitLength() != MODULUS_BITS) {
                throw malformed;
            }
            PublicKey publicKey =
                factory.generatePublic(new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent()));
            byte[] spki = publicKey.getEncoded();
            String id = HexFormat.of()
                .formatHex(Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(spki), KEY_ID_BYTES));
            privateKeys.put(id, key);
            return new PublicKeyInfo(id, Base64.getEncoder().encodeToString(spki));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw malformed;
        }
    }
}
