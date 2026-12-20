package com.zettab.ahms.sync;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.JsonNode;

/**
 * Stand-ins for the patient module (AHMS-49) and a duplicate check (AHMS-56): an offline registration that maps its
 * temporary number, a visit that names the patient, and a post-upload check that records what it was told.
 */
@TestConfiguration
public class TempNumberTestHandlers {

    public static final String PERMISSION = "test.temp.write";
    public static final List<JsonNode> VISITS = new CopyOnWriteArrayList<>();
    public static final List<PostUploadCheck.AppliedChange> CHECKED = new CopyOnWriteArrayList<>();
    public static final AtomicBoolean CHECK_FAILS = new AtomicBoolean();

    /** Registers a patient: payload {@code {temp, permanent, reject}}; maps temp to permanent in the change's transaction. */
    @Bean
    SyncChangeHandler registerHandler(TempNumbers tempNumbers) {
        return handler("test.register", false, context -> {
            String permanent = context.payload().get("permanent").asString();
            tempNumbers.map(context.deviceId(), "PATIENT", context.payload().get("temp").asString(), permanent,
                context.principal().userId(), context.ipAddress());
            if (context.payload().path("reject").asBoolean(false)) {
                throw new ChangeRejectedException("RULE_BROKEN");
            }
            return permanent;
        });
    }

    /** A visit that names its patient by number, as typed on the offline computer. */
    @Bean
    SyncChangeHandler visitHandler() {
        return handler("test.visit", true, context -> {
            VISITS.add(context.payload());
            return "V-" + context.payload().get("id").asString();
        });
    }

    @Bean
    PostUploadCheck recordingCheck() {
        return change -> {
            CHECKED.add(change);
            if (CHECK_FAILS.get()) {
                throw new IllegalStateException("check broke");
            }
        };
    }

    private static SyncChangeHandler handler(String type, boolean remaps,
        java.util.function.Function<ChangeContext, String> body) {
        return new SyncChangeHandler() {
            @Override
            public String changeType() {
                return type;
            }

            @Override
            public boolean remapsTempNumbers() {
                return remaps;
            }

            @Override
            public String requiredPermission() {
                return PERMISSION;
            }

            @Override
            public String apply(ChangeContext context) {
                return body.apply(context);
            }
        };
    }
}
