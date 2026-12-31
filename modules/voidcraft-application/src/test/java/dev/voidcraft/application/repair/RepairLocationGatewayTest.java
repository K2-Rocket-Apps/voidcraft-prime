package dev.voidcraft.application.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRecipe;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 acceptance criterion 1's location and range half, at the boundary that owns it.
 *
 * <p>{@code RepairLocationGateway} is where "can this actor reach this cell" is actually decided:
 * {@code FabricRepairAccess} composes it, and everything above it only consumes the verdict. It
 * names no Minecraft type, so unlike the adapter it can be driven directly — which matters,
 * because every other repair case in this change stubs the access port and therefore asserts on a
 * verdict rather than on the mapping that produces one.
 *
 * <p>{@code worldTarget} is also a named ship-local to world conversion, which the working
 * agreement requires to carry tests rather than only a naming convention.
 */
class RepairLocationGatewayTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(9L), new ShipEpoch(2L));
    private static final ActorKey CREW = new ActorKey(77L);
    private static final BlockCell CELL = new BlockCell(3, 4, 5);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @Test
    void eachAuthoritativeVerdictMapsToItsOwnNamedRepairFault() {
        record Case(ProximityVerdict verdict, Optional<RepairFaultCode> expected) {
        }
        for (Case scenario : new Case[] {
                new Case(ProximityVerdict.WITHIN, Optional.empty()),
                new Case(ProximityVerdict.OUT_OF_RANGE, Optional.of(RepairFaultCode.OUT_OF_RANGE)),
                new Case(ProximityVerdict.NOT_ON_THIS_SHIP, Optional.of(RepairFaultCode.OUT_OF_RANGE)),
                new Case(ProximityVerdict.NOT_PRESENT, Optional.of(RepairFaultCode.INTERRUPTED))}) {
            RepairLocationGateway gateway = new RepairLocationGateway(
                    missingLocator(), verdictPort(scenario.verdict()), frameAt(0, 0, 0));

            assertEquals(scenario.expected(), gateway.validateProximity(action(), task()),
                    scenario.verdict() + " must map to its own named outcome");
        }
    }

    @Test
    void everyProximityVerdictIsMappedSoANewOneCannotFallThroughSilently() {
        for (ProximityVerdict verdict : ProximityVerdict.values()) {
            RepairLocationGateway gateway = new RepairLocationGateway(
                    missingLocator(), verdictPort(verdict), frameAt(0, 0, 0));

            // A switch that stopped covering the enum would not compile; this asserts the weaker
            // but still useful property that no verdict produces a surprising third state.
            Optional<RepairFaultCode> fault = gateway.validateProximity(action(), task());
            assertTrue(fault.isEmpty() || fault.get() == RepairFaultCode.OUT_OF_RANGE
                            || fault.get() == RepairFaultCode.INTERRUPTED,
                    verdict + " produced an unexpected fault: " + fault);
        }
    }

    @Test
    void anUnaddressableShipIsReportedAsUnavailableRatherThanAsOutOfRange() {
        RepairLocationGateway gateway = new RepairLocationGateway(
                missingLocator(),
                query -> ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, SHIP)),
                frameAt(0, 0, 0));

        assertEquals(Optional.of(RepairFaultCode.SHIP_UNAVAILABLE),
                gateway.validateProximity(action(), task()),
                "a ship that cannot be addressed is a different answer from a crew standing too far away");
    }

    @Test
    void theProximityQueryCarriesTheActorTheShipTheTargetCellAndTheConfiguredReach() {
        ProximityQuery[] seen = new ProximityQuery[1];
        RepairLocationGateway gateway = new RepairLocationGateway(
                missingLocator(),
                query -> {
                    seen[0] = query;
                    return ShipResult.of(ProximityVerdict.WITHIN);
                },
                frameAt(0, 0, 0));

        gateway.validateProximity(action(), task());

        assertEquals(CREW, seen[0].actor(), "the verdict must be asked about the real actor");
        assertEquals(SHIP, seen[0].ship(), "and the exact ship incarnation the task was issued for");
        assertEquals(CELL, seen[0].station(), "and the server-owned target cell, not a client's claim");
        assertEquals(RepairLocationGateway.REPAIR_REACH_METRES, seen[0].radiusMetres(),
                "and the configured reach rather than an ad-hoc distance");
    }

    @Test
    void aComponentTargetIsAskedAboutAtItsOwnCell() {
        ProximityQuery[] seen = new ProximityQuery[1];
        RepairLocationGateway gateway = new RepairLocationGateway(
                missingLocator(),
                query -> {
                    seen[0] = query;
                    return ShipResult.of(ProximityVerdict.WITHIN);
                },
                frameAt(0, 0, 0));
        BlockCell componentCell = new BlockCell(9, 9, 9);

        gateway.validateProximity(action(), componentTask(componentCell));

        assertEquals(componentCell, seen[0].station(),
                "a component task must be reached at the cell the component actually occupies");
    }

    @Test
    void theWorldTargetIsTheLiveFramesConversionOfTheServerOwnedCell() {
        RepairLocationGateway gateway = new RepairLocationGateway(
                missingLocator(), verdictPort(ProximityVerdict.WITHIN), frameAt(1_000, 64, 2_000));

        RepairWorldTarget target = gateway.worldTarget(task()).orElseThrow();

        assertEquals(OVERWORLD, target.dimension());
        // The frame anchors model (0,0,0) at world (1000,64,2000), so the centre of cell (3,4,5)
        // lands three and a half, four and a half, and five and a half metres out along each axis.
        assertEquals(1_003.5, target.point().x(), 1.0e-9);
        assertEquals(68.5, target.point().y(), 1.0e-9);
        assertEquals(2_005.5, target.point().z(), 1.0e-9);
    }

    @Test
    void aShipWithNoLiveFrameHasNoWorldTargetRatherThanAGuessedOne() {
        RepairLocationGateway gateway = new RepairLocationGateway(
                missingLocator(),
                verdictPort(ProximityVerdict.WITHIN),
                noFrame());

        assertTrue(gateway.worldTarget(task()).isEmpty(),
                "an unplaced ship must yield no world position at all");
    }

    @Test
    void theGatewayRefusesToBeBuiltWithoutItsAuthoritativePorts() {
        assertThrows(NullPointerException.class, () -> new RepairLocationGateway(
                null, verdictPort(ProximityVerdict.WITHIN), frameAt(0, 0, 0)));
        assertThrows(NullPointerException.class, () -> new RepairLocationGateway(
                missingLocator(), null, frameAt(0, 0, 0)));
        assertThrows(NullPointerException.class, () -> new RepairLocationGateway(
                missingLocator(), verdictPort(ProximityVerdict.WITHIN), null));
    }

    private static RepairActionKey action() {
        return new RepairActionKey(CREW, 1L);
    }

    private static RepairTask task() {
        return new RepairTask(
                new RepairTaskId(1L),
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                recipe(),
                new BlockTypeId("voidcraft", "hull_plating"),
                "damage:1");
    }

    private static RepairTask componentTask(BlockCell cell) {
        return new RepairTask(
                new RepairTaskId(2L),
                SHIP,
                RepairKind.COMPONENT,
                new RepairTarget.Component(
                        new dev.voidcraft.model.component.ComponentKey(5L),
                        new dev.voidcraft.model.component.ComponentRevision(1L),
                        cell),
                componentRecipe(),
                BlockTypeId.AIR,
                "damage:2");
    }

    private static RepairRecipe componentRecipe() {
        return new RepairRecipe(
                RepairKind.COMPONENT,
                RepairTools.COMPONENT_KIT,
                new RepairMaterial(new BlockTypeId("voidcraft", "component_parts"), 1),
                3,
                BlockTypeId.AIR);
    }

    private static RepairRecipe recipe() {
        return new RepairRecipe(
                RepairKind.HULL_SEAL,
                RepairTools.HULL_SEALER,
                new RepairMaterial(new BlockTypeId("voidcraft", "hull_plating"), 1),
                3,
                new BlockTypeId("voidcraft", "hull_plating"));
    }

    private static ShipProximityPort verdictPort(ProximityVerdict verdict) {
        return query -> ShipResult.of(verdict);
    }

    private static ShipStatePort frameAt(double x, double y, double z) {
        return new StubState(ShipResult.of(new ShipFrame(
                OVERWORLD, ModelPoint.ORIGIN, new WorldPoint(x, y, z), Rotation.IDENTITY, 1.0)));
    }

    private static ShipStatePort noFrame() {
        return new StubState(ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, SHIP)));
    }

    private static ShipLocatorPort missingLocator() {
        return new StubLocator();
    }

    /** Answers one scripted frame; every other question is outside this gateway's surface. */
    private record StubState(ShipResult<ShipFrame> frame) implements ShipStatePort {

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return frame;
        }

        @Override
        public ShipResult<dev.voidcraft.model.ship.ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("the repair location gateway reads no kinematics");
        }
    }

    /** The gateway's locator surface is only used by the Fabric ingress, which is not under test. */
    private static final class StubLocator implements ShipLocatorPort {

        @Override
        public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
            return Optional.empty();
        }

        @Override
        public Optional<dev.voidcraft.model.space.ShipBlockSite> shipOwningPlacedBlock(PlacedBlock block) {
            return Optional.empty();
        }

        @Override
        public ShipResult<java.util.List<ShipHandle>> shipsIntersecting(
                dev.voidcraft.model.space.WorldAabb box) {
            return ShipResult.of(java.util.List.of());
        }

        @Override
        public double maxIntersectionEdgeMetres() {
            return 64.0;
        }
    }
}
