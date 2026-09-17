package dev.voidcraft.diagnostics.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LockInspectionTest {

    private static final ShipKey OWN_SHIP = new ShipKey(11L);
    private static final ShipKey OTHER_SHIP = new ShipKey(12L);
    private static final ShipKey TARGET_A = new ShipKey(4242L);
    private static final ShipKey TARGET_B = new ShipKey(4243L);
    private static final ShipKey TARGET_C = new ShipKey(4244L);
    private static final String OPERATOR = "operator";

    private final Map<ObserverId, ShipKey> seats = new LinkedHashMap<>();
    private final ObserverShipIndex index = observer -> Optional.ofNullable(seats.get(observer));

    private ObserverId seat(long id, ShipKey aboard) {
        ObserverId observer = new ObserverId(id);
        seats.put(observer, aboard);
        return observer;
    }

    private static LockRecord held(
            ObserverId observer,
            ShipKey target,
            long token,
            int deliveredQualityPermille,
            int interferencePermille,
            long openedAt) {
        return new LockRecord(observer, target, new ContactToken(token),
                new LockCycle(LockState.LOCKED, 1000, 40, 0), interferencePermille,
                deliveredQualityPermille, Optional.empty(), LockCause.SUSTAINED,
                new TickStamp(openedAt), new TickStamp(openedAt + 1L), 3L);
    }

    private static LockRecord acquiring(ObserverId observer, ShipKey target, long token) {
        return new LockRecord(observer, target, new ContactToken(token),
                new LockCycle(LockState.ACQUIRING, 260, 0, 0), 40, 0, Optional.empty(),
                LockCause.PROGRESS, new TickStamp(50L), new TickStamp(55L), 2L);
    }

    private PermissionedLockInspector inspector(
            LockRegistry registry,
            LockInspectionAuthority authority,
            int locksPerRead,
            int readsPerTick,
            int maximumPrincipals,
            int auditCapacity) {
        return new PermissionedLockInspector(registry, index, authority, locksPerRead, readsPerTick,
                maximumPrincipals, auditCapacity);
    }

    @Test
    @DisplayName("a permitted operator sees every lock the ship's crew holds and the target of each")
    void permittedReadNamesTheTargets() {
        ObserverId tactical = seat(1L, OWN_SHIP);
        ObserverId science = seat(2L, OWN_SHIP);
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        registry.put(held(tactical, TARGET_A, 7L, 900, 420, 10L));
        registry.put(acquiring(science, TARGET_B, 9L));

        PermissionedLockInspector inspector =
                inspector(registry, principal -> true, 8, 4, 4, 8);
        LockInspection inspection = inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(60L))
                .value().orElseThrow();

        assertEquals(OWN_SHIP, inspection.ship());
        assertEquals(2, inspection.locks().size());
        assertEquals(2, inspection.heldLocks());
        assertFalse(inspection.truncated());

        LockInspection.LockRow locked = inspection.locks().get(0);
        assertEquals(tactical, locked.observer());
        assertEquals(TARGET_A, locked.target(),
                "the inspector is the one lock view that names the target");
        assertEquals(new ContactToken(7L), locked.contact());
        assertEquals(LockState.LOCKED, locked.state());
        assertEquals(LockCause.SUSTAINED, locked.lastCause());
        assertEquals(900, locked.deliveredQualityPermille());
        assertEquals(1000, locked.progressPermille());
        assertEquals(40, locked.graceTicksRemaining());
        assertEquals(0, locked.retentionTicksRemaining());
        assertEquals(50, locked.openTicks());
        assertTrue(locked.guiding());

        LockInspection.LockRow acquiring = inspection.locks().get(1);
        assertEquals(TARGET_B, acquiring.target());
        assertEquals(LockState.ACQUIRING, acquiring.state());
        assertEquals(260, acquiring.progressPermille());
        assertEquals(0, acquiring.deliveredQualityPermille(),
                "an acquisition in progress steers nothing");
        assertFalse(acquiring.guiding());
    }

    @Test
    @DisplayName("jamming is an exact permille to the capability holder and a band to everyone else")
    void interferenceIsExactHereAndCoarseElsewhere() {
        ObserverId tactical = seat(1L, OWN_SHIP);
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        registry.put(held(tactical, TARGET_A, 7L, 900, 420, 10L));
        registry.put(held(tactical, TARGET_B, 8L, 600, 40, 10L));

        PermissionedLockInspector inspector =
                inspector(registry, principal -> true, 8, 4, 4, 8);
        LockInspection inspection = inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(60L))
                .value().orElseThrow();

        assertEquals(420, inspection.locks().get(0).interferencePermille(),
                "the operator holding the capability is the one reader that gets the figure");
        assertEquals(InterferenceBand.MODERATE, inspection.locks().get(0).interferenceBand());
        assertEquals(InterferenceBand.NONE, inspection.locks().get(1).interferenceBand(),
                "the band is derived, so the two can never disagree");
    }

    @Test
    @DisplayName("an unauthorised caller allocates no rate state and cannot probe for the ship")
    void unauthorisedCallerAllocatesNothing() {
        ObserverId tactical = seat(1L, OWN_SHIP);
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        registry.put(held(tactical, TARGET_A, 7L, 900, 420, 10L));

        PermissionedLockInspector inspector =
                inspector(registry, principal -> principal.equals(OPERATOR), 8, 4, 4, 8);
        InspectionRefusal real = inspector.inspect("intruder", OWN_SHIP, new TickStamp(1L))
                .refusal().orElseThrow();
        InspectionRefusal invented =
                inspector.inspect("intruder", new ShipKey(9_999L), new TickStamp(1L))
                        .refusal().orElseThrow();

        assertEquals(InspectionRefusal.UNAUTHORIZED, real);
        assertEquals(real, invented, "a refusal names no ship state, so neither can be told apart");
        assertEquals(0, inspector.trackedPrincipals(),
                "an unauthorised caller allocates no rate state");
        assertTrue(inspector.audit().isEmpty(), "a refused read is not an audited disclosure");
    }

    @Test
    @DisplayName("every admitted read is audited, and the trail drops oldest rather than growing")
    void auditRingIsBounded() {
        ObserverId tactical = seat(1L, OWN_SHIP);
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        registry.put(held(tactical, TARGET_A, 7L, 900, 420, 0L));

        PermissionedLockInspector inspector =
                inspector(registry, principal -> true, 8, 8, 4, 3);
        for (long tick = 1L; tick <= 20L; tick++) {
            assertTrue(inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(tick)).value()
                    .isPresent());
        }

        assertEquals(3, inspector.audit().size(),
                "calling the thing it audits cannot grow the trail past its capacity");
        LockAuditEntry latest = inspector.audit().get(inspector.audit().size() - 1);
        assertEquals(OPERATOR, latest.principal());
        assertEquals(OWN_SHIP, latest.ship());
        assertEquals(20L, latest.tick());
        assertEquals(1, latest.disclosed());
    }

    @Test
    @DisplayName("more locks than the cap reports the cap and the true count instead of truncating")
    void overTheCapReportsTheCap() {
        ObserverId tactical = seat(1L, OWN_SHIP);
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        registry.put(held(tactical, TARGET_A, 7L, 900, 420, 10L));
        registry.put(held(tactical, TARGET_B, 8L, 800, 40, 10L));
        registry.put(held(tactical, TARGET_C, 9L, 700, 0, 10L));

        PermissionedLockInspector inspector =
                inspector(registry, principal -> true, 2, 4, 4, 8);
        LockInspection inspection = inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(60L))
                .value().orElseThrow();

        assertEquals(2, inspection.locks().size());
        assertEquals(2, inspection.cap());
        assertEquals(3, inspection.heldLocks(), "the count the operator needs is the real one");
        assertTrue(inspection.truncated());
        assertEquals(2, inspector.audit().get(0).disclosed(),
                "the audit records what was disclosed, not what was held");
    }

    @Test
    @DisplayName("a read for one ship never discloses the locks another ship's crew holds")
    void locksOfOtherCrewsAreNotDisclosed() {
        ObserverId ours = seat(1L, OWN_SHIP);
        ObserverId theirs = seat(2L, OTHER_SHIP);
        ObserverId unseated = new ObserverId(3L);
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        registry.put(held(ours, TARGET_A, 7L, 900, 420, 10L));
        registry.put(held(theirs, TARGET_B, 8L, 800, 40, 10L));
        registry.put(held(unseated, TARGET_C, 9L, 700, 0, 10L));

        PermissionedLockInspector inspector =
                inspector(registry, principal -> true, 8, 8, 4, 8);
        LockInspection ourside = inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(60L))
                .value().orElseThrow();
        LockInspection theirside = inspector.inspect(OPERATOR, OTHER_SHIP, new TickStamp(60L))
                .value().orElseThrow();

        assertEquals(1, ourside.locks().size());
        assertEquals(TARGET_A, ourside.locks().get(0).target());
        assertEquals(1, theirside.locks().size());
        assertEquals(TARGET_B, theirside.locks().get(0).target());
    }

    @Test
    @DisplayName("a ship whose crew holds no locks is an empty answer rather than a refusal")
    void noLocksIsAnAnswer() {
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        PermissionedLockInspector inspector =
                inspector(registry, principal -> true, 8, 4, 4, 8);

        LockInspection inspection = inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(60L))
                .value().orElseThrow();
        assertTrue(inspection.locks().isEmpty());
        assertEquals(0, inspection.heldLocks());
        assertFalse(inspection.truncated());
    }

    @Test
    @DisplayName("a permitted operator is still rate-limited, per tick and per principal count")
    void permittedIsStillLimited() {
        ObserverId tactical = seat(1L, OWN_SHIP);
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        registry.put(held(tactical, TARGET_A, 7L, 900, 420, 0L));

        PermissionedLockInspector inspector =
                inspector(registry, principal -> true, 8, 2, 1, 8);
        assertTrue(inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(1L)).value().isPresent());
        assertTrue(inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(1L)).value().isPresent());
        assertEquals(InspectionRefusal.RATE_LIMITED,
                inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(1L)).refusal().orElseThrow());
        assertEquals(InspectionRefusal.TOO_MANY_PRINCIPALS,
                inspector.inspect("second-operator", OWN_SHIP, new TickStamp(1L))
                        .refusal().orElseThrow());

        assertEquals(1, inspector.trackedPrincipals());
        inspector.release(OPERATOR);
        assertEquals(0, inspector.trackedPrincipals());
    }

    @Test
    @DisplayName("replaying an earlier tick is refused rather than reopening the rate window")
    void replayingAnEarlierTickIsRefused() {
        ObserverId tactical = seat(1L, OWN_SHIP);
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        registry.put(held(tactical, TARGET_A, 7L, 900, 420, 0L));

        PermissionedLockInspector inspector =
                inspector(registry, principal -> true, 8, 1, 4, 8);
        assertTrue(inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(9L)).value().isPresent());
        assertEquals(InspectionRefusal.RATE_LIMITED,
                inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(9L)).refusal().orElseThrow());
        assertEquals(InspectionRefusal.STALE_TICK,
                inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(8L)).refusal().orElseThrow());
        assertTrue(inspector.inspect(OPERATOR, OWN_SHIP, new TickStamp(10L)).value().isPresent());
    }

    @Test
    @DisplayName("the inspector refuses to be built without real limits")
    void limitsAreRequired() {
        LockRegistry registry = new LockRegistry(LockTuning.DEFAULT);
        assertThrows(IllegalArgumentException.class,
                () -> inspector(registry, principal -> true, 0, 4, 4, 8));
        assertThrows(IllegalArgumentException.class,
                () -> inspector(registry, principal -> true, 8, 0, 4, 8));
        assertThrows(IllegalArgumentException.class,
                () -> inspector(registry, principal -> true, 8, 4, 0, 8));
        assertThrows(IllegalArgumentException.class,
                () -> inspector(registry, principal -> true, 8, 4, 4, 0));
    }

    @Test
    @DisplayName("an inspection cannot claim to have disclosed more locks than the ship holds")
    void inspectionCountsAreConsistent() {
        assertThrows(IllegalArgumentException.class,
                () -> new LockInspection(OWN_SHIP, List.of(), -1, 4));
        assertThrows(IllegalArgumentException.class,
                () -> new LockInspection(OWN_SHIP, List.of(), 0, 0));
    }
}
