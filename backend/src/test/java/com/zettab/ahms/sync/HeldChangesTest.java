package com.zettab.ahms.sync;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class HeldChangesTest {

    @Test
    void withRecoveryOffNoCopyIsOpenedEvenWithAnOldKey() {
        String key = SealedCopies.newPrivateKey();
        SealedCopy.Binding binding = new SealedCopy.Binding("REC1", 1, "k1", "7");
        SealedCopy copy = SealedCopies.seal(new RecoveryKeys(key, "", false).current().orElseThrow(), binding,
            ("{\"type\":\"test.note\",\"payload\":{},\"eventAt\":\"2026-12-18T08:00:00Z\","
                + "\"enteredAt\":\"2026-12-18T08:00:00Z\",\"previousSeq\":0}").getBytes(UTF_8));
        JsonMapper json = JsonMapper.builder().build();

        assertThat(new HeldChanges(null, new RecoveryKeys("", key, false), json).open(copy, binding)).isEmpty();
        assertThat(new HeldChanges(null, new RecoveryKeys(key, "", false), json).open(copy, binding)).isPresent();
    }
}
