package com.zettab.ahms.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TempNumberRewriterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    @Test
    void collectsEveryStringValueAtAnyDepth() {
        JsonNode payload = json("{\"patientNo\":\"TMP-REC1-0001\",\"lines\":[{\"ref\":\"TMP-REC1-0002\"},\"x\"],"
            + "\"count\":3,\"nested\":{\"deep\":{\"v\":\"y\"}}}");

        assertThat(TempNumberRewriter.stringValues(payload))
            .containsExactlyInAnyOrder("TMP-REC1-0001", "TMP-REC1-0002", "x", "y");
    }

    @Test
    void replacesAnExactMatchAndLeavesTheRestAlone() {
        JsonNode payload = json("{\"patientNo\":\"TMP-REC1-0001\",\"note\":\"seen TMP-REC1-0001 today\","
            + "\"count\":1,\"lines\":[{\"ref\":\"TMP-REC1-0001\"},{\"ref\":\"TMP-REC1-0009\"}]}");

        JsonNode result = TempNumberRewriter.rewrite(payload, Map.of("TMP-REC1-0001", "PID000007"));

        assertThat(result).isEqualTo(json("{\"patientNo\":\"PID000007\",\"note\":\"seen TMP-REC1-0001 today\","
            + "\"count\":1,\"lines\":[{\"ref\":\"PID000007\"},{\"ref\":\"TMP-REC1-0009\"}]}"));
    }

    @Test
    void neverChangesAFieldName() {
        JsonNode payload = json("{\"TMP-REC1-0001\":\"kept\"}");

        assertThat(TempNumberRewriter.rewrite(payload, Map.of("TMP-REC1-0001", "PID000007"))).isEqualTo(payload);
    }

    @Test
    void doesNotChangeTheOriginalPayload() {
        JsonNode payload = json("{\"patientNo\":\"TMP-REC1-0001\"}");

        TempNumberRewriter.rewrite(payload, Map.of("TMP-REC1-0001", "PID000007"));

        assertThat(payload).isEqualTo(json("{\"patientNo\":\"TMP-REC1-0001\"}"));
    }

    @Test
    void withNoMappingsTheSamePayloadComesBack() {
        JsonNode payload = json("{\"patientNo\":\"TMP-REC1-0001\"}");

        assertThat(TempNumberRewriter.rewrite(payload, Map.of())).isSameAs(payload);
    }

    @Test
    void rewritesAPayloadThatIsOneString() {
        assertThat(TempNumberRewriter.rewrite(json("\"TMP-REC1-0001\""), Map.of("TMP-REC1-0001", "PID000007")))
            .isEqualTo(json("\"PID000007\""));
        assertThat(TempNumberRewriter.stringValues(json("\"a\""))).isEqualTo(Set.of("a"));
    }
}
