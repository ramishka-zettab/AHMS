package com.zettab.ahms.sync;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.shared.error.FieldIssue;
import com.zettab.ahms.shared.error.InvalidInputException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Stand-ins for a stock and a money module: an upload that clashes, and a module that checks the correction. */
@TestConfiguration
public class ConflictTestHandlers {

    public static final String STOCK_PERMISSION = "test.stock.write";
    public static final String VALID_CORRECTION = "ADJ-1";

    public static final List<SyncConflictHandler.Clash> VERIFIED = new CopyOnWriteArrayList<>();

    @Bean
    SyncChangeHandler dispenseHandler() {
        return clashing("test.dispense", ConflictKind.STOCK, "test_stock");
    }

    @Bean
    SyncChangeHandler paymentHandler() {
        return clashing("test.payment", ConflictKind.MONEY, "test_money");
    }

    @Bean
    SyncConflictHandler stockConflicts() {
        return correcting("test_stock");
    }

    @Bean
    SyncConflictHandler moneyConflicts() {
        return correcting("test_money");
    }

    private static SyncChangeHandler clashing(String type, ConflictKind kind, String entity) {
        return new SyncChangeHandler() {
            @Override
            public String changeType() {
                return type;
            }

            @Override
            public String requiredPermission() {
                return STOCK_PERMISSION;
            }

            @Override
            public String apply(ChangeContext context) {
                throw new SyncConflictException(new ConflictDraft(kind, entity,
                    context.payload().get("id").asString(), null, null,
                    Map.of("quantity", "5"), Map.of("quantity", "2")));
            }
        };
    }

    private static SyncConflictHandler correcting(String entity) {
        return new SyncConflictHandler() {
            @Override
            public String entity() {
                return entity;
            }

            @Override
            public boolean canView(AhmsPrincipal principal) {
                return principal.holds(STOCK_PERMISSION);
            }

            @Override
            public void verifyCorrection(Clash clash, String reference, AhmsPrincipal principal) {
                VERIFIED.add(clash);
                if (!VALID_CORRECTION.equals(reference)) {
                    throw new InvalidInputException(List.of(FieldIssue.of("correctionRef", "invalid")));
                }
            }
        };
    }
}
