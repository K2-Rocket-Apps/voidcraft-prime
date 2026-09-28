package dev.voidcraft.diagnostics.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.tractor.TractorPowerPort;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link PermissionedTractorInspector}: a tractor row names its target, so reading one is
 * permissioned, rate-limited, audited, and refuses a replayed tick — like the lock inspector.
 */
class PermissionedTractorInspectorTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final TickStamp TICK = new TickStamp(50);

    private final ComponentRegistry registry = new ComponentRegistry(TractorTypes.catalog());
    private final TractorSystem tractors = new TractorSystem(registry, TractorPowerPort.SHED);

    @Test
    @DisplayName("an operator without the capability is refused before anything is read")
    void unauthorisedIsRefused() {
        PermissionedTractorInspector inspector = inspector(principal -> false, 2, 4);
        InspectionResponse<PermissionedTractorInspector.Inspection> response = inspector.inspect("anyone", SHIP, TICK);
        assertEquals(Optional.of(InspectionRefusal.UNAUTHORIZED), response.refusal());
        assertEquals(0, inspector.trackedPrincipals());
        assertTrue(inspector.audit().isEmpty());
    }

    @Test
    @DisplayName("reads are limited per operator per tick, and an earlier tick is refused, not a new window")
    void rateWindowRefusesReplay() {
        PermissionedTractorInspector inspector = inspector(principal -> true, 2, 4);
        assertTrue(inspector.inspect("op", SHIP, TICK).value().isPresent());
        assertTrue(inspector.inspect("op", SHIP, TICK).value().isPresent());
        assertEquals(Optional.of(InspectionRefusal.RATE_LIMITED), inspector.inspect("op", SHIP, TICK).refusal());
        assertEquals(Optional.of(InspectionRefusal.STALE_TICK),
                inspector.inspect("op", SHIP, new TickStamp(TICK.tick() - 1)).refusal());
        assertTrue(inspector.inspect("op", SHIP, TICK.next()).value().isPresent());
    }

    @Test
    @DisplayName("an admitted read lists the ship's emitters, capped, and is audited in a bounded ring")
    void readListsAndAudits() {
        for (int i = 0; i < 3; i++) {
            registry.register(SHIP, TractorTypes.EMITTER,
                    new ComponentPlacement(new BlockCell(i, 0, 0), new ModelVector(0, 0, 1)),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(TractorEmitterExtension.initial(TractorTypes.EMITTER)), ComponentCause.FIXTURE, TICK);
        }
        PermissionedTractorInspector inspector = new PermissionedTractorInspector(
                tractors, principal -> true, 2, 8, 4, 2);
        PermissionedTractorInspector.Inspection inspection =
                inspector.inspect("op", SHIP, TICK).value().orElseThrow();
        assertEquals(3, inspection.emitterCount());
        assertEquals(2, inspection.emitters().size());
        assertTrue(inspection.truncated());
        inspector.inspect("op", SHIP, TICK);
        inspector.inspect("op", SHIP, TICK);
        assertEquals(2, inspector.audit().size(), "the audit ring is bounded");
    }

    @Test
    @DisplayName("the number of operators holding rate state is bounded")
    void principalsAreBounded() {
        PermissionedTractorInspector inspector = inspector(principal -> true, 1, 2);
        inspector.inspect("a", SHIP, TICK);
        inspector.inspect("b", SHIP, TICK);
        assertEquals(Optional.of(InspectionRefusal.TOO_MANY_PRINCIPALS), inspector.inspect("c", SHIP, TICK).refusal());
    }

    private PermissionedTractorInspector inspector(
            dev.voidcraft.diagnostics.component.InspectionAuthority authority, int readsPerTick, int principals) {
        return new PermissionedTractorInspector(tractors, authority, 8, readsPerTick, principals, 16);
    }
}
