package com.zettab.ahms.sync;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/** What a computer does, for tests: makes throwaway keys and seals a copy. */
public final class SealedCopies {

    private SealedCopies() { }

    /** A new RSA private key as {@code OFFLINE_RECOVERY_KEY} holds it. */
    public static String newPrivateKey() {
        return newPrivateKey(3072);
    }

    static String newPrivateKey(int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(bits);
            return Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static SealedCopy seal(RecoveryKeys.PublicKeyInfo key, SealedCopy.Binding binding, byte[] plaintext) {
        try {
            PublicKey publicKey = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key.publicKey())));
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(256);
            SecretKey dataKey = generator.generateKey();
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(Cipher.ENCRYPT_MODE, dataKey, new GCMParameterSpec(128, iv));
            aes.updateAAD(binding.additionalData());
            Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPPadding");
            rsa.init(Cipher.ENCRYPT_MODE, publicKey, new OAEPParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
            Base64.Encoder base64 = Base64.getEncoder();
            return new SealedCopy(key.id(), base64.encodeToString(rsa.doFinal(dataKey.getEncoded())),
                base64.encodeToString(iv), base64.encodeToString(aes.doFinal(plaintext)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
