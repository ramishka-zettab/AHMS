package com.zettab.ahms.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The data-scope rules as pure functions of the principal. The seeded-defaults case is in ScopeSqlIT. */
class DataScopeTest {

    private static DataScope scope(Map<String, Boolean> grants, Map<String, ScopeLevel> stores, Set<String> wards) {
        return DataScope.of(new AhmsPrincipal("u1", grants, stores, wards));
    }

    @Test
    void readNeedsViewOrFull() {
        DataScope scope = scope(Map.of(), Map.of("S1", ScopeLevel.FULL, "S2", ScopeLevel.VIEW, "S3", ScopeLevel.NONE),
            Set.of());
        assertThat(scope.storeLocations(StoreAccess.READ, "store1.receive")).containsExactlyInAnyOrder("S1", "S2");
        assertThatCode(() -> scope.requireStore("S2", StoreAccess.READ, "store1.receive")).doesNotThrowAnyException();
        assertThatThrownBy(() -> scope.requireStore("S3", StoreAccess.READ, "store1.receive"))
            .isInstanceOf(ScopeViolationException.class);
        assertThatThrownBy(() -> scope.requireStore("S9", StoreAccess.READ, "store1.receive"))
            .isInstanceOf(ScopeViolationException.class);
    }

    @Test
    void writeNeedsFullLevelAndFullGrant() {
        DataScope scope = scope(Map.of("store1.receive", false),
            Map.of("S1", ScopeLevel.FULL, "S2", ScopeLevel.VIEW), Set.of());
        assertThat(scope.storeLocations(StoreAccess.WRITE, "store1.receive")).containsExactly("S1");
        assertThatCode(() -> scope.requireStore("S1", StoreAccess.WRITE, "store1.receive")).doesNotThrowAnyException();
        assertThatThrownBy(() -> scope.requireStore("S2", StoreAccess.WRITE, "store1.receive"))
            .isInstanceOf(ScopeViolationException.class);
    }

    @Test
    void writeWithoutTheActionKeyIsRefusedEvenAtFullLevel() {
        DataScope scope = scope(Map.of(), Map.of("S1", ScopeLevel.FULL), Set.of());
        assertThat(scope.storeLocations(StoreAccess.WRITE, "store1.receive")).isEmpty();
    }

    @Test
    void adminWithLimitedStoreGrantCannotWrite() {
        DataScope scope = scope(Map.of("store1.receive", true), Map.of("S1", ScopeLevel.FULL), Set.of());
        assertThat(scope.storeLocations(StoreAccess.WRITE, "store1.receive")).isEmpty();
        assertThat(scope.storeLocations(StoreAccess.READ, "store1.receive")).containsExactly("S1");
        assertThatThrownBy(() -> scope.requireStore("S1", StoreAccess.WRITE, "store1.receive"))
            .isInstanceOf(ScopeViolationException.class);
    }

    @Test
    void adminWithStoreRoleCanWrite() {
        // Admin's limited grant merged with a store keeper's full grant arrives as one full grant.
        DataScope scope = scope(Map.of("store1.receive", false), Map.of("S1", ScopeLevel.FULL), Set.of());
        assertThat(scope.storeLocations(StoreAccess.WRITE, "store1.receive")).containsExactly("S1");
    }

    @Test
    void nurseOutsideOwnWardIsRefused() {
        DataScope scope = scope(Map.of("ward.view", true), Map.of(), Set.of("W1"));
        assertThat(scope.wardIds()).containsExactly("W1");
        assertThatCode(() -> scope.requireWard("W1")).doesNotThrowAnyException();
        assertThatThrownBy(() -> scope.requireWard("W2")).isInstanceOf(ScopeViolationException.class);
    }

    @Test
    void therapistLimitedGrantMeansOwnRecordsOnly() {
        DataScope scope = scope(Map.of("therapy.record", true), Map.of(), Set.of());
        assertThat(scope.ownRecordsOnly("therapy.record")).isTrue();
    }

    @Test
    void fullGrantMeansNotOwnRecordsOnly() {
        DataScope scope = scope(Map.of("therapy.record", false), Map.of(), Set.of());
        assertThat(scope.ownRecordsOnly("therapy.record")).isFalse();
        assertThat(scope.ownRecordsOnly("not.held")).isFalse();
    }

    @Test
    void aMissingLocationOrWardIsOutsideTheScopeNotAnError() {
        DataScope scope = scope(Map.of("store1.view", false), Map.of("S1", ScopeLevel.FULL), Set.of("W1"));
        assertThatThrownBy(() -> scope.requireStore(null, StoreAccess.READ, "store1.view"))
            .isInstanceOf(ScopeViolationException.class);
        assertThatThrownBy(() -> scope.requireWard(null)).isInstanceOf(ScopeViolationException.class);
    }
}
