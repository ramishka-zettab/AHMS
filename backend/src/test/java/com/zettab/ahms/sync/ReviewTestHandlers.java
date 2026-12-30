package com.zettab.ahms.sync;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Stand-ins for module services that {@link HeldReviewIT} approves entries through. Their author is a real user, so they
 * require a permission from the catalogue. Imported by {@link SyncTestHandlers} rather than by the test, so that it
 * shares that configuration's Spring context: every further context holds database connections of its own.
 */
@TestConfiguration
class ReviewTestHandlers {

    static final List<ChangeContext> APPLIED = new CopyOnWriteArrayList<>();
    static final List<PostUploadCheck.AppliedChange> CHECKED = new CopyOnWriteArrayList<>();

    @Bean
    SyncChangeHandler reviewNote() {
        return handler("review.note", context -> {
            APPLIED.add(context);
            return "N-" + context.payload().get("id").asString();
        });
    }

    @Bean
    SyncChangeHandler reviewReject() {
        return handler("review.reject", context -> {
            throw new ChangeRejectedException("RULE_BROKEN");
        });
    }

    @Bean
    SyncChangeHandler reviewInvalid() {
        return handler("review.invalid", context -> {
            throw new com.zettab.ahms.shared.error.InvalidInputException(
                List.of(com.zettab.ahms.shared.error.FieldIssue.of("name", "NotBlank")));
        });
    }

    @Bean
    SyncChangeHandler reviewClash() {
        return handler("review.clash", context -> {
            throw new SyncConflictException(new ConflictDraft(ConflictKind.RECORD, "review_thing", "1", 1L, 2L,
                Map.of("a", "1"), Map.of("a", "2")));
        });
    }

    @Bean
    PostUploadCheck reviewCheck() {
        return change -> {
            if (change.changeType().startsWith("review.")) {
                CHECKED.add(change);
            }
        };
    }

    private static SyncChangeHandler handler(String type,
            java.util.function.Function<ChangeContext, String> body) {
        return new SyncChangeHandler() {
            @Override
            public String changeType() {
                return type;
            }

            @Override
            public String requiredPermission() {
                return "patient.create";
            }

            @Override
            public String apply(ChangeContext context) {
                return body.apply(context);
            }
        };
    }
}
