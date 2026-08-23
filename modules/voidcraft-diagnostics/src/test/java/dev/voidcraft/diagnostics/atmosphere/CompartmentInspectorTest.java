package dev.voidcraft.diagnostics.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.diagnostics.component.InspectionResponse;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.atmosphere.fixture.HullFixtureWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Compartment diagnostics answer from retained authoritative state, stay bounded, and disclose
 * nothing to a principal the server has not authorised.
 */
class CompartmentInspectorTest {

    private static final ShipKey SHIP = new ShipKey(28L);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);
    private static final String OPERATOR = "operator";

    private static final class Fixture {
        private final HullFixtureWorld world = new HullFixtureWorld();
        private final CompartmentTopologySystem system;
        private final ShipHandle handle = new ShipHandle(SHIP, ShipEpoch.INITIAL);

        private Fixture() {
            CompartmentTopologyScheduler scheduler = new CompartmentTopologyScheduler(
                    CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
            system = new CompartmentTopologySystem(
                    scheduler,
                    ProductionSealCatalog.create(),
                    world,
                    new ComponentRegistry(new ComponentTypeCatalog()));
            world.addStructureListener(system);
            // Two rooms, one vent between them, one torch inside the port room.
            world.placeBox(SHIP, ORIGIN, 9, 5, 5, AtmosphereTypes.HULL_PLATING);
            for (int y = 0; y < 5; y++) {
                for (int z = 0; z < 5; z++) {
                    world.place(SHIP, new BlockCell(4, y, z), AtmosphereTypes.HULL_PLATING);
                }
            }
            world.place(SHIP, new BlockCell(4, 2, 2), AtmosphereTypes.ATMOSPHERE_VENT);
            world.place(SHIP, new BlockCell(1, 1, 1), new BlockTypeId("minecraft", "torch"));
            world.setExtent(SHIP, BlockRegion.between(ORIGIN, new BlockCell(8, 4, 4)));
            system.register(handle, world.tick());
        }

        private void settle() {
            for (int pass = 0; pass < 256; pass++) {
                world.advanceTick();
                system.applyStructureEvents(world.tick(), 4_096);
                system.pumpTopology();
                if (!system.dirty(SHIP)) {
                    return;
                }
            }
            throw new IllegalStateException("topology did not settle");
        }
    }

    @Test
    @DisplayName("an inspection names compartments, apertures, versions, and the last cause")
    void inspectionNamesTheWholePicture() {
        Fixture fixture = new Fixture();
        fixture.settle();
        CompartmentInspector inspector = new CompartmentInspector(fixture.system);

        CompartmentInspector.ShipInspection inspection = inspector.inspectShip(SHIP);

        assertTrue(inspection.tracked());
        assertEquals(2, inspection.compartments().size());
        assertEquals(0, inspection.compartmentsOmitted());
        assertEquals(1, inspection.connections().size());
        assertEquals("VENT", inspection.connections().get(0).kind());
        assertFalse(inspection.dirty());
        assertTrue(inspection.ownershipValid());
        assertEquals(0L, inspection.pendingCells());
        assertFalse(inspection.wholeShipPending());
        assertEquals(0, inspection.durableBreachCells());
        assertEquals(3 * 3 * 3 * 2, inspection.totalVolumeCells());
        assertTrue(inspection.occupiedRegions() > 0);
        assertTrue(inspection.lastCause().isPresent());
        assertTrue(inspection.mirrorVersion() > 0L);
    }

    @Test
    @DisplayName("an untracked ship answers untracked rather than throwing or inventing state")
    void untrackedShipsAnswerUntracked() {
        Fixture fixture = new Fixture();
        CompartmentInspector inspector = new CompartmentInspector(fixture.system);

        CompartmentInspector.ShipInspection inspection = inspector.inspectShip(new ShipKey(99L));

        assertFalse(inspection.tracked());
        assertTrue(inspection.compartments().isEmpty());
        assertTrue(inspector.describe(new ShipKey(99L)).get(0).contains("no compartment mirror"));
    }

    @Test
    @DisplayName("visualization resolves a bounded slice and refuses an unbounded one")
    void visualizationIsBounded() {
        Fixture fixture = new Fixture();
        fixture.settle();
        CompartmentInspector inspector = new CompartmentInspector(fixture.system, 64, 64);

        List<CompartmentInspector.CellLine> slice = inspector.visualize(
                SHIP, BlockRegion.between(new BlockCell(0, 2, 2), new BlockCell(8, 2, 2)));

        assertEquals(9, slice.size());
        assertEquals(CellSubstance.SOLID, slice.get(0).substance());
        assertTrue(slice.get(0).compartment().isEmpty(), "a wall belongs to no compartment");
        assertTrue(slice.get(1).compartment().isPresent(), "port room air is a member");
        assertEquals(CellSubstance.VENT, slice.get(4).substance());
        assertTrue(slice.get(4).compartment().isEmpty(), "a connector is not a member");
        assertTrue(slice.get(5).compartment().isPresent());
        assertFalse(
                slice.get(1).compartment().equals(slice.get(5).compartment()),
                "the vent separates two compartments");

        assertThrows(
                IllegalArgumentException.class,
                () -> inspector.visualize(
                        SHIP, BlockRegion.between(ORIGIN, new BlockCell(40, 40, 40))));
    }

    @Test
    @DisplayName("an unauthorised principal learns nothing, not even whether the ship exists")
    void unauthorisedPrincipalsLearnNothing() {
        Fixture fixture = new Fixture();
        fixture.settle();
        PermissionedCompartmentInspector inspector = new PermissionedCompartmentInspector(
                new CompartmentInspector(fixture.system), OPERATOR::equals, 4, 2);

        InspectionResponse<CompartmentInspector.ShipInspection> refused =
                inspector.inspectShip("intruder", SHIP, new TickStamp(1L));
        InspectionResponse<CompartmentInspector.ShipInspection> missing =
                inspector.inspectShip("intruder", new ShipKey(99L), new TickStamp(1L));

        assertEquals(InspectionRefusal.UNAUTHORIZED, refused.refusal().orElseThrow());
        assertEquals(InspectionRefusal.UNAUTHORIZED, missing.refusal().orElseThrow());
        assertEquals(0, inspector.trackedPrincipals(), "a refusal allocates no rate state");
    }

    @Test
    @DisplayName("an authorised principal is still rate limited per tick")
    void authorisedPrincipalsAreRateLimited() {
        Fixture fixture = new Fixture();
        fixture.settle();
        PermissionedCompartmentInspector inspector = new PermissionedCompartmentInspector(
                new CompartmentInspector(fixture.system), OPERATOR::equals, 4, 2);
        TickStamp tick = new TickStamp(7L);

        assertTrue(inspector.inspectShip(OPERATOR, SHIP, tick).value().isPresent());
        assertTrue(inspector.inspectShip(OPERATOR, SHIP, tick).value().isPresent());
        assertEquals(
                InspectionRefusal.RATE_LIMITED,
                inspector.inspectShip(OPERATOR, SHIP, tick).refusal().orElseThrow());
        assertTrue(inspector.inspectShip(OPERATOR, SHIP, tick.next()).value().isPresent());
        assertEquals(
                InspectionRefusal.STALE_TICK,
                inspector.inspectShip(OPERATOR, SHIP, new TickStamp(1L)).refusal().orElseThrow());
        inspector.releasePrincipal(OPERATOR);
        assertEquals(0, inspector.trackedPrincipals());
    }

    @Test
    @DisplayName("an over-sized visualization is refused, not thrown, through the permission gate")
    void oversizedVisualizationIsRefused() {
        Fixture fixture = new Fixture();
        fixture.settle();
        PermissionedCompartmentInspector inspector = new PermissionedCompartmentInspector(
                new CompartmentInspector(fixture.system, 64, 16), OPERATOR::equals, 4, 8);

        InspectionResponse<List<CompartmentInspector.CellLine>> refused = inspector.visualize(
                OPERATOR, SHIP, BlockRegion.between(ORIGIN, new BlockCell(8, 4, 4)),
                new TickStamp(1L));

        assertEquals(InspectionRefusal.REQUEST_TOO_LARGE, refused.refusal().orElseThrow());
    }

    @Test
    @DisplayName("described lines report the backlog and the cause while a rebuild is queued")
    void describedLinesReportTheBacklog() {
        Fixture fixture = new Fixture();
        fixture.settle();
        fixture.world.authoredEdit(
                fixture.handle, new BlockCell(2, 2, 2), AtmosphereTypes.HULL_PLATING);
        CompartmentInspector inspector = new CompartmentInspector(fixture.system);

        List<String> lines = inspector.describe(SHIP);

        assertTrue(lines.get(0).contains("DIRTY"), lines.get(0));
        assertTrue(lines.get(0).contains("backlog 1 cells"), lines.get(0));
        assertTrue(
                lines.stream().anyMatch(line -> line.contains("last cause AUTHORED_BLOCK_EDIT")),
                String.join("\n", lines));
    }
}
