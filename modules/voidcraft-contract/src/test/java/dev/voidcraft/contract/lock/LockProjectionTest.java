package dev.voidcraft.contract.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import java.lang.reflect.RecordComponent;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: what one seat may be shown about one of its own locks, and the shape that keeps the
 * target's identity out of it.
 */
class LockProjectionTest {

    @Test
    @DisplayName("a held lock carries its quality, its progress, and its own interference band")
    void aHeldLockCarriesItsNumbers() {
        LockProjection projection = new LockProjection(
                new ContactToken(7L), LockState.LOCKED, LockCause.SUSTAINED, 820, 1000,
                InterferenceBand.LIGHT);

        assertEquals(new ContactToken(7L), projection.contact());
        assertEquals(LockState.LOCKED, projection.state());
        assertEquals(LockCause.SUSTAINED, projection.cause());
        assertEquals(820, projection.deliveredQualityPermille());
        assertEquals(1000, projection.progressPermille());
        assertEquals(InterferenceBand.LIGHT, projection.interference());
        assertTrue(projection.guiding());
    }

    @Test
    @DisplayName("an acquisition in progress is not guiding, so it delivers nothing")
    void anAcquisitionDeliversNothing() {
        LockProjection acquiring = new LockProjection(
                new ContactToken(7L), LockState.ACQUIRING, LockCause.PROGRESS, 0, 400,
                InterferenceBand.NONE);
        assertEquals(0, acquiring.deliveredQualityPermille());
        assertFalse(acquiring.guiding());

        assertThrows(IllegalArgumentException.class, () -> new LockProjection(
                new ContactToken(7L), LockState.ACQUIRING, LockCause.PROGRESS, 1, 400,
                InterferenceBand.NONE));
        assertThrows(IllegalArgumentException.class, () -> new LockProjection(
                new ContactToken(7L), LockState.BROKEN, LockCause.GRACE_EXPIRED, 600, 0,
                InterferenceBand.SEVERE));
    }

    @Test
    @DisplayName("a permille outside its range is refused rather than clamped")
    void permilleRangesAreEnforced() {
        assertThrows(IllegalArgumentException.class, () -> new LockProjection(
                new ContactToken(1L), LockState.LOCKED, LockCause.ACQUIRED, 1001, 1000,
                InterferenceBand.NONE));
        assertThrows(IllegalArgumentException.class, () -> new LockProjection(
                new ContactToken(1L), LockState.LOCKED, LockCause.ACQUIRED, -1, 1000,
                InterferenceBand.NONE));
        assertThrows(IllegalArgumentException.class, () -> new LockProjection(
                new ContactToken(1L), LockState.LOCKED, LockCause.ACQUIRED, 800, 1001,
                InterferenceBand.NONE));
        assertThrows(IllegalArgumentException.class, () -> new LockProjection(
                new ContactToken(1L), LockState.LOCKED, LockCause.ACQUIRED, 800, -1,
                InterferenceBand.NONE));
    }

    @Test
    @DisplayName("every reference is required, so no field arrives absent and is read as a default")
    void nullsAreRefused() {
        assertThrows(NullPointerException.class, () -> new LockProjection(
                null, LockState.LOCKED, LockCause.ACQUIRED, 800, 1000, InterferenceBand.NONE));
        assertThrows(NullPointerException.class, () -> new LockProjection(
                new ContactToken(1L), null, LockCause.ACQUIRED, 800, 1000, InterferenceBand.NONE));
        assertThrows(NullPointerException.class, () -> new LockProjection(
                new ContactToken(1L), LockState.LOCKED, null, 800, 1000, InterferenceBand.NONE));
        assertThrows(NullPointerException.class, () -> new LockProjection(
                new ContactToken(1L), LockState.LOCKED, LockCause.ACQUIRED, 800, 1000, null));
    }

    /**
     * The structural claim, asserted structurally. {@code LockRecord} and {@code TargetSolution}
     * live in {@code voidcraft-domain}, which this module's classpath does not carry, so a
     * component that named the target could not compile here at all. What this pins is the weaker
     * but checkable half: that no component was ever added whose type is something other than the
     * five the observer already owns, through which a target identity could be smuggled.
     */
    @Test
    @DisplayName("every component is a value the observer already holds")
    void componentsAreOnlyObserverOwnedValues() {
        Set<Class<?>> permitted = Set.of(
                ContactToken.class, LockState.class, LockCause.class, InterferenceBand.class,
                int.class);
        for (RecordComponent component : LockProjection.class.getRecordComponents()) {
            assertTrue(permitted.contains(component.getType()),
                    component.getName() + " is a " + component.getType()
                            + ", which is not a value this observer already holds");
        }
        assertEquals(6, LockProjection.class.getRecordComponents().length);
    }
}
