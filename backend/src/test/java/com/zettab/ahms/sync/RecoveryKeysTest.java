package com.zettab.ahms.sync;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringWriter;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.RSAPrivateCrtKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Properties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class RecoveryKeysTest {

    private static final SealedCopy.Binding BINDING = new SealedCopy.Binding("REC1", 12, "key-12", "7");
    private static final byte[] PLAINTEXT = "{\"name\":\"x\"}".getBytes(UTF_8);

    private static String key;
    private static String otherKey;

    @BeforeAll
    static void makeKeys() {
        key = SealedCopies.newPrivateKey();
        otherKey = SealedCopies.newPrivateKey();
    }

    private static RecoveryKeys keys(String current, String old) {
        return new RecoveryKeys(current, old, true);
    }

    private static SealedCopy sealedWith(String privateKey) {
        return SealedCopies.seal(keys(privateKey, "").current().orElseThrow(), BINDING, PLAINTEXT);
    }

    @Test
    void opensWhatWasSealedForItsPublicKey() {
        assertThat(keys(key, "").open(sealedWith(key), BINDING)).isEqualTo(PLAINTEXT);
    }

    @Test
    void opensACopyMadeByWebCrypto() throws Exception {
        Properties sample = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/recovery/web-crypto-sample.properties");
                Reader reader = new InputStreamReader(in, UTF_8)) {
            sample.load(reader);
        }
        RecoveryKeys keys = keys(privateKey(sample), "");
        SealedCopy copy = new SealedCopy(keys.current().orElseThrow().id(), sample.getProperty("wrappedKey"),
            sample.getProperty("iv"), sample.getProperty("data"));
        SealedCopy.Binding binding = new SealedCopy.Binding(sample.getProperty("deviceId"),
            Long.parseLong(sample.getProperty("seq")), sample.getProperty("idempotencyKey"),
            sample.getProperty("authorId"));

        assertThat(new String(keys.open(copy, binding), UTF_8)).isEqualTo(sample.getProperty("plaintext"));
    }

    /** The sample's throwaway key, rebuilt from its primes. */
    private static String privateKey(Properties sample) throws GeneralSecurityException, IOException {
        BigInteger p = new BigInteger(sample.getProperty("throwawayTestPrimeP"), 16);
        BigInteger q = new BigInteger(sample.getProperty("throwawayTestPrimeQ"), 16);
        BigInteger e = BigInteger.valueOf(65537);
        BigInteger p1 = p.subtract(BigInteger.ONE);
        BigInteger q1 = q.subtract(BigInteger.ONE);
        BigInteger d = e.modInverse(p1.multiply(q1).divide(p1.gcd(q1)));
        return Base64.getEncoder().encodeToString(KeyFactory.getInstance("RSA").generatePrivate(
            new RSAPrivateCrtKeySpec(p.multiply(q), e, d, p, q, d.mod(p1), d.mod(q1), q.modInverse(p))).getEncoded());
    }

    @Test
    void theBoundFieldsAreEncodedWithTheirByteLengths() {
        assertThat(HexFormat.of().formatHex(new SealedCopy.Binding("REC1", 12, "é", "7").additionalData()))
            .isEqualTo("00000014" + HexFormat.of().formatHex("ahms.offline-copy.v1".getBytes(UTF_8))
                + "0000000452454331" + "000000023132" + "00000002c3a9" + "0000000137");
    }

    @Test
    void doesNotOpenForAnotherComputerNumberKeyOrAuthor() {
        SealedCopy copy = sealedWith(key);

        for (SealedCopy.Binding wrong : new SealedCopy.Binding[] {
                new SealedCopy.Binding("REC2", 12, "key-12", "7"), new SealedCopy.Binding("REC1", 13, "key-12", "7"),
                new SealedCopy.Binding("REC1", 12, "key-13", "7"), new SealedCopy.Binding("REC1", 12, "key-12", "8")}) {
            assertThatThrownBy(() -> keys(key, "").open(copy, wrong)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void doesNotOpenChangedOrUnreadableData() {
        SealedCopy copy = sealedWith(key);
        byte[] data = Base64.getDecoder().decode(copy.data());
        data[0] ^= 1;

        for (SealedCopy changed : new SealedCopy[] {
                new SealedCopy(copy.keyId(), copy.wrappedKey(), copy.iv(), Base64.getEncoder().encodeToString(data)),
                new SealedCopy(copy.keyId(), copy.data(), copy.iv(), copy.data()),
                new SealedCopy(copy.keyId(), copy.wrappedKey(), "AAAA", copy.data()),
                new SealedCopy(copy.keyId(), copy.wrappedKey(), copy.iv(), "not base64!"),
                new SealedCopy(copy.keyId(), null, copy.iv(), copy.data())}) {
            assertThatThrownBy(() -> keys(key, "").open(changed, BINDING))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void doesNotOpenACopyOfAKeyItDoesNotHave() {
        SealedCopy copy = sealedWith(otherKey);

        assertThatThrownBy(() -> keys(key, "").open(copy, BINDING))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("key");
    }

    @Test
    void anOldKeyStillOpensButIsNotHandedOut() {
        SealedCopy copy = sealedWith(otherKey);
        RecoveryKeys rotated = keys(key, " " + otherKey + " ,");

        assertThat(rotated.open(copy, BINDING)).isEqualTo(PLAINTEXT);
        assertThat(rotated.current().orElseThrow()).isEqualTo(keys(key, "").current().orElseThrow());
        assertThat(rotated.current().orElseThrow().id()).isNotEqualTo(copy.keyId());
    }

    @Test
    void withoutAKeyNothingIsHandedOutAndTheDeviceApiWarns(CapturedOutput output) {
        assertThat(keys("", "").current()).isEmpty();
        assertThat(output).contains("OFFLINE_RECOVERY_KEY is not set");
    }

    @Test
    void withoutAKeyAndWithTheDeviceApiOffNothingIsLogged(CapturedOutput output) {
        assertThat(new RecoveryKeys(" ", "", false).current()).isEmpty();
        assertThat(output).doesNotContain("OFFLINE_RECOVERY_KEY");
    }

    @Test
    void aMalformedKeyStopsTheStartWithoutShowingIt() {
        String truncated = key.substring(0, 200);
        for (String bad : new String[] {"not*base64*secret", truncated, SealedCopies.newPrivateKey(2048)}) {
            assertRefused(() -> keys(bad, ""), "OFFLINE_RECOVERY_KEY", bad);
            assertRefused(() -> keys(key, bad), "OFFLINE_RECOVERY_OLD_KEYS", bad);
        }
    }

    private static void assertRefused(Runnable start, String setting, String secret) {
        assertThatThrownBy(start::run).isInstanceOf(IllegalStateException.class).hasMessageContaining(setting)
            .satisfies(e -> {
                StringWriter trace = new StringWriter();
                e.printStackTrace(new PrintWriter(trace));
                assertThat(trace.toString()).doesNotContain(secret.substring(0, 12));
                assertThat(e.getCause()).isNull();
            });
    }
}
