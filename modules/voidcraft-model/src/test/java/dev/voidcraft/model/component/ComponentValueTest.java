package dev.voidcraft.model.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentKeyTest {

    @Test
    @DisplayName("a positive key is accepted")
    void positiveKeyIsAccepted() {
        assertEquals(1L, new ComponentKey(1L).value());
    }

    @Test
    @DisplayName("zero and negative keys are refused so an uninitialised field cannot pass")
    void nonPositiveKeysAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ComponentKey(0L));
        assertThrows(IllegalArgumentException.class, () -> new ComponentKey(-1L));
    }
}

class ComponentHealthTest {

    @Test
    @DisplayName("current is allowed from zero to maximum")
    void currentRange() {
        assertEquals(0, new ComponentHealth(0, 10).current());
        assertEquals(10, new ComponentHealth(10, 10).current());
        assertTrue(new ComponentHealth(1, 10).isIntact());
        assertTrue(!new ComponentHealth(0, 10).isIntact());
    }

    @Test
    @DisplayName("maximum below one, or current outside 0..maximum, is refused")
    void invalidHealthIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ComponentHealth(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ComponentHealth(-1, 10));
        assertThrows(IllegalArgumentException.class, () -> new ComponentHealth(11, 10));
    }
}

class ComponentOperatingStateTest {

    @Test
    @DisplayName("operating-state ordinals are append-only for the persistence schema")
    void ordinalsAreStable() {
        assertEquals(0, ComponentOperatingState.OPERATIONAL.ordinal());
        assertEquals(1, ComponentOperatingState.DEGRADED.ordinal());
        assertEquals(2, ComponentOperatingState.INOPERATIVE.ordinal());
        assertEquals(3, ComponentOperatingState.DESTROYED.ordinal());
        assertEquals(4, ComponentOperatingState.DISCONNECTED.ordinal());
        assertEquals(5, ComponentOperatingState.values().length);
    }
}

class ComponentCauseTest {

    @Test
    @DisplayName("cause ordinals are append-only for the persistence schema")
    void ordinalsAreStable() {
        assertEquals(0, ComponentCause.EXPLICIT_MUTATION.ordinal());
        assertEquals(1, ComponentCause.PERSISTENCE_REHYDRATE.ordinal());
        assertEquals(2, ComponentCause.FIXTURE.ordinal());
        assertEquals(3, ComponentCause.DISCOVERY.ordinal());
        assertEquals(4, ComponentCause.REVALIDATION.ordinal());
        assertEquals(5, ComponentCause.DAMAGE.ordinal());
        assertEquals(6, ComponentCause.REPAIR.ordinal());
        assertEquals(7, ComponentCause.OWNERSHIP_RECONCILIATION.ordinal());
        assertEquals(8, ComponentCause.STRUCTURAL_SUPPORT.ordinal());
        assertEquals(9, ComponentCause.values().length);
    }
}
