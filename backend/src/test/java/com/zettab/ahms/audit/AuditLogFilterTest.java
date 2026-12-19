package com.zettab.ahms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AuditLogFilterTest {

    private static final Instant T1 = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-01-02T00:00:00Z");

    @Test
    void blankTextAndUserAreTreatedAsAbsent() {
        AuditLogFilter filter = new AuditLogFilter("  ", null, null, "");
        assertThat(filter.userId()).isNull();
        assertThat(filter.q()).isNull();
        assertThat(filter.qPattern()).isNull();
    }

    @Test
    void textSearchIsAContainsPatternWithWildcardsEscaped() {
        assertThat(new AuditLogFilter(null, null, null, "abc").qPattern()).isEqualTo("%abc%");
        assertThat(new AuditLogFilter(null, null, null, "50%_a\\b").qPattern()).isEqualTo("%50\\%\\_a\\\\b%");
    }

    @Test
    void fromAfterToIsRejectedOnTheToField() {
        assertThatThrownBy(() -> new AuditLogFilter(null, T2, T1, null))
            .isInstanceOfSatisfying(InvalidInputException.class,
                e -> assertThat(e.issues()).containsExactly(FieldIssue.of("to", "Range")));
    }

    @Test
    void equalFromAndToIsAllowed() {
        assertThat(new AuditLogFilter(null, T1, T1, null).from()).isEqualTo(T1);
    }

    @Test
    void textAndUserLongerThanTheColumnAreRejected() {
        String tooLong = "x".repeat(AuditLogFilter.MAX_TEXT_LENGTH + 1);
        assertThatThrownBy(() -> new AuditLogFilter(tooLong, null, null, tooLong))
            .isInstanceOfSatisfying(InvalidInputException.class,
                e -> assertThat(e.issues()).containsExactlyInAnyOrder(
                    FieldIssue.of("userId", "Size"), FieldIssue.of("q", "Size")));
        assertThat(new AuditLogFilter("x".repeat(AuditLogFilter.MAX_TEXT_LENGTH), null, null, null).userId())
            .hasSize(AuditLogFilter.MAX_TEXT_LENGTH);
    }
}
