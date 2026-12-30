package com.zettab.ahms.sync;

import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Stand-ins for module services: they record what the sync layer asked them to apply. */
@TestConfiguration
@Import(ReviewTestHandlers.class)
public class SyncTestHandlers {

    public static final String WRITE_PERMISSION = "test.sync.write";
    public static final List<ChangeContext> APPLIED = new CopyOnWriteArrayList<>();
    public static final AtomicBoolean FAIL_ON_BOOM = new AtomicBoolean();

    @Bean
    SyncChangeHandler noteHandler() {
        return handler("test.note", context -> {
            APPLIED.add(context);
            return "N-" + context.payload().get("id").asString();
        });
    }

    @Bean
    SyncChangeHandler ruleBreakingHandler() {
        return handler("test.reject", context -> {
            throw new ChangeRejectedException("RULE_BROKEN");
        });
    }

    /** Writes to the database first, then refuses: the sync layer must roll the write back. */
    @Bean
    SyncChangeHandler writeThenRefuseHandler(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS public.sync_test_scratch (ref text)");
        return handler("test.write-then-reject", context -> {
            jdbc.update("INSERT INTO public.sync_test_scratch (ref) VALUES (?)", context.deviceId());
            throw new ChangeRejectedException("RULE_BROKEN");
        });
    }

    @Bean
    SyncChangeHandler invalidInputHandler() {
        return handler("test.invalid", context -> {
            throw new InvalidInputException(List.of(FieldIssue.of("name", "NotBlank")));
        });
    }

    @Bean
    SyncChangeHandler deniedHandler() {
        return handler("test.denied", context -> {
            throw new AccessDeniedException("module scope");
        });
    }

    @Bean
    SyncChangeHandler flakyHandler() {
        return handler("test.boom", context -> {
            if (FAIL_ON_BOOM.get()) {
                throw new IllegalStateException("database went away");
            }
            APPLIED.add(context);
            return "B-" + context.payload().get("id").asString();
        });
    }

    /** A registration: its payload names the temporary number of the record it creates. */
    @Bean
    SyncChangeHandler registrationHandler() {
        SyncChangeHandler body = handler("test.register", context -> {
            APPLIED.add(context);
            return "R-" + context.payload().get("tempNumber").asString();
        });
        return new SyncChangeHandler() {
            @Override
            public String changeType() {
                return body.changeType();
            }

            @Override
            public String requiredPermission() {
                return body.requiredPermission();
            }

            @Override
            public String ownTempNumber(tools.jackson.databind.JsonNode payload) {
                return payload.path("tempNumber").asString(null);
            }

            @Override
            public String apply(ChangeContext context) {
                return body.apply(context);
            }
        };
    }

    private static SyncChangeHandler handler(String type, java.util.function.Function<ChangeContext, String> body) {
        return new SyncChangeHandler() {
            @Override
            public String changeType() {
                return type;
            }

            @Override
            public String requiredPermission() {
                return WRITE_PERMISSION;
            }

            @Override
            public String apply(ChangeContext context) {
                return body.apply(context);
            }
        };
    }
}
