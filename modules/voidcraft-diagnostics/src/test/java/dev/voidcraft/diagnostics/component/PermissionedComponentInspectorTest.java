package dev.voidcraft.diagnostics.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PermissionedComponentInspectorTest {

    @Test
    void permissionRunsBeforeRateAllocationAndRefusalDoesNotRevealExistence() {
        ComponentRecord record = registerOne();
        ComponentRegistry registry = registryWith(record);
        PermissionedComponentInspector inspector = new PermissionedComponentInspector(
                new ComponentInspector(registry),
                "operator"::equals,
                1,
                2);

        InspectionResponse<ComponentInspector.ComponentInspection> existing =
                inspector.inspect("ordinary-client", record.key(), new TickStamp(0L));
        InspectionResponse<ComponentInspector.ComponentInspection> unknown =
                inspector.inspect("ordinary-client", new ComponentKey(99L), new TickStamp(0L));

        assertEquals(InspectionRefusal.UNAUTHORIZED, existing.refusal().orElseThrow());
        assertEquals(existing.refusal(), unknown.refusal());
        assertEquals(0, inspector.trackedPrincipals());
    }

    @Test
    void authorizedInspectionIsRateLimitedPerTickAndPrincipalMapIsBounded() {
        ComponentRecord record = registerOne();
        PermissionedComponentInspector inspector = new PermissionedComponentInspector(
                new ComponentInspector(registryWith(record)),
                principal -> principal.startsWith("operator"),
                1,
                2);

        assertTrue(inspector.inspect("operator-a", record.key(), new TickStamp(0L)).value().isPresent());
        assertTrue(inspector.inspectShip("operator-a", record.ship(), new TickStamp(0L)).value().isPresent());
        assertEquals(
                InspectionRefusal.RATE_LIMITED,
                inspector.inspect("operator-a", record.key(), new TickStamp(0L))
                        .refusal()
                        .orElseThrow());
        assertEquals(
                InspectionRefusal.TOO_MANY_PRINCIPALS,
                inspector.inspect("operator-b", record.key(), new TickStamp(1L))
                        .refusal()
                        .orElseThrow());
        assertTrue(inspector.inspect("operator-a", record.key(), new TickStamp(1L)).value().isPresent());
        assertEquals(1, inspector.trackedPrincipals());
    }

    private static ComponentRecord registerOne() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        return registry.register(
                new ShipKey(1L),
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                new TickStamp(0L)).orElseThrow();
    }

    private static ComponentRegistry registryWith(ComponentRecord record) {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog(), 2L, 8_192);
        registry.restoreShip(record.ship(), java.util.List.of(record)).orElseThrow();
        return registry;
    }
}
