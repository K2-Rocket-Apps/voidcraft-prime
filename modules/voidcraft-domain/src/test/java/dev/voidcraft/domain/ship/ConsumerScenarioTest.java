package dev.voidcraft.domain.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The compile-contract scenarios Issue #6 requires.
 *
 * <p>Each one is a planned Phase 2 to 11 consumer written against the Ship API alone. The point is
 * not that the arithmetic is right — other tests cover that — but that the consumer can be
 * <i>expressed</i> without a Valkyrien Skies type, without a Minecraft type, and without a
 * capability the API does not offer. A scenario that cannot compile is a hole in the specification,
 * which is why these were written before the ports were.
 *
 * <p>The double they run against is deliberately a test-local one. The shipped deterministic
 * adapter is {@code voidcraft-adapter-fake} and belongs to Issue #7.
 */
class ConsumerScenarioTest {

    @Nested
    @DisplayName("shield hit mapping (Issue #20)")
    class ShieldHitMapping {

        /**
         * A torpedo arrives at a world position. The consumer needs to know which ship it hit,
         * which of the ship's six regions faces the impact, and which block is under it.
         */
        @Test
        @DisplayName("a world impact becomes a ship, a ship-local direction, and a block cell")
        void worldImpactMapsToShipLocalGeometry() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle ship = api.ship();
            WorldPoint impact = api.worldPointOfModelPoint(new ModelPoint(3.5, 8.5, 8.5));

            Optional<ShipHandle> hit = api.locator().shipManagingChunkAt(api.dimension(), impact);
            assertEquals(Optional.of(ship), hit);

            ShipFrame frame = api.state().frameOf(ship).orElseThrow();
            ModelPoint local = frame.toModel(impact);
            BlockCell cell = local.containingCell();
            assertEquals(new BlockCell(3, 8, 8), cell);

            ShipKinematics kinematics = api.state().kinematicsOf(ship).orElseThrow();
            ModelVector fromCentre = local.minus(kinematics.mass().centreOfMassInModel());
            assertTrue(fromCentre.x() < 0.0, "the impact is on the -X side of the centre of mass");

            BlockSample sample = api.blocks().sample(ship, cell).orElseThrow();
            assertEquals(new BlockTypeId("minecraft", "stone"), sample.type());
            assertTrue(sample.solid());
        }

        @Test
        @DisplayName("a chunk claim is not a block, so the consumer must still sample the cell")
        void chunkClaimIsNotOccupancy() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            WorldPoint emptySpaceInsideTheClaim =
                    api.worldPointOfModelPoint(new ModelPoint(3.5, 40.5, 8.5));

            assertEquals(Optional.of(api.ship()),
                    api.locator().shipManagingChunkAt(api.dimension(), emptySpaceInsideTheClaim));

            ShipFrame frame = api.state().frameOf(api.ship()).orElseThrow();
            BlockCell cell = frame.toModel(emptySpaceInsideTheClaim).containingCell();
            assertFalse(api.blocks().sample(api.ship(), cell).orElseThrow().solid());
        }
    }

    @Nested
    @DisplayName("force at a position (Issues #12 and #13)")
    class ForceAtPosition {

        @Test
        @DisplayName("a thruster's placement becomes a net wrench and one published frame")
        void thrusterPlacementBecomesAWrench() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle ship = api.ship();
            ShipKinematics kinematics = api.state().kinematicsOf(ship).orElseThrow();
            ModelPoint centreOfMass = kinematics.mass().centreOfMassInModel();

            ModelPoint thruster = new ModelPoint(8.5, 8.5, 14.5);
            ModelVector thrust = new ModelVector(0, 0, -20_000);
            ModelVector arm = thruster.minus(centreOfMass);
            Wrench wrench = new Wrench(thrust, arm.cross(thrust));

            api.physics().publish(new ActuatorFrame(
                    ship, 1L, new TickStamp(500), ActuatorGeneration.INITIAL, wrench));

            ActuatorFrame published = api.physics().lastPublished().orElseThrow();
            assertEquals(-20_000.0, published.wrench().forceNewtons().z());
            assertTrue(published.wrench().torqueNewtonMetres().length() > 0.0,
                    "an off-centre thruster must produce torque");
        }

        @Test
        @DisplayName("a frame version that does not advance is a contract violation, not backpressure")
        void nonMonotonicFrameVersionThrows() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ActuatorFrame first = new ActuatorFrame(
                    api.ship(), 4L, new TickStamp(1), ActuatorGeneration.INITIAL, Wrench.ZERO);
            api.physics().publish(first);
            assertThrows(ShipApiContractViolation.class, () -> api.physics().publish(new ActuatorFrame(
                    api.ship(), 4L, new TickStamp(2), ActuatorGeneration.INITIAL, Wrench.ZERO)));
        }
    }

    @Nested
    @DisplayName("block damage (Issues #23 and #24)")
    class BlockDamage {

        @Test
        @DisplayName("an interaction resolves into one atomic plan that commits whole or not at all")
        void damageCommitsAtomically() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle ship = api.ship();

            BlockMutationPlan plan = new BlockMutationPlan(ship, new PlanId(1), List.of(
                    new BlockMutation.RemoveBlock(new BlockCell(3, 8, 8)),
                    new BlockMutation.RemoveBlock(new BlockCell(4, 8, 8)),
                    new BlockMutation.SetBlock(new BlockCell(5, 8, 8), new BlockTypeId("minecraft", "cobblestone"))));

            CommittedPlan committed = api.blocks().commit(plan).orElseThrow();
            assertEquals(new PlanId(1), committed.plan());
            assertEquals(3, committed.mutationCount());

            assertFalse(api.blocks().sample(ship, new BlockCell(3, 8, 8)).orElseThrow().solid());
            assertEquals(new BlockTypeId("minecraft", "cobblestone"),
                    api.blocks().sample(ship, new BlockCell(5, 8, 8)).orElseThrow().type());
        }

        @Test
        @DisplayName("a plan naming a superseded incarnation is refused without mutating anything")
        void stalePlanRefused() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle stale = api.ship();
            api.simulateDimensionChange();

            ShipResult<CommittedPlan> refused = api.blocks().commit(new BlockMutationPlan(
                    stale, new PlanId(2), List.of(new BlockMutation.RemoveBlock(new BlockCell(3, 8, 8)))));
            assertEquals(FaultCode.EPOCH_SUPERSEDED, refused.fault().orElseThrow().code());
            assertTrue(api.blocks().sample(api.ship(), new BlockCell(3, 8, 8)).orElseThrow().solid());
        }

        @Test
        @DisplayName("an empty plan is refused at construction, because committing nothing is not a plan")
        void emptyPlanRefused() {
            assertThrows(IllegalArgumentException.class,
                    () -> new BlockMutationPlan(ScenarioShipApi.withOneQuarterTurnedShip().ship(),
                            new PlanId(3), List.of()));
        }

        @Test
        @DisplayName("a plan does not alias the list the caller still holds")
        void planCopiesItsMutations() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            List<BlockMutation> mutable = new ArrayList<>();
            mutable.add(new BlockMutation.RemoveBlock(new BlockCell(3, 8, 8)));
            BlockMutationPlan plan = new BlockMutationPlan(api.ship(), new PlanId(4), mutable);
            mutable.add(new BlockMutation.RemoveBlock(new BlockCell(4, 8, 8)));
            assertEquals(1, plan.mutations().size());
        }
    }

    @Nested
    @DisplayName("component lookup (Issue #9)")
    class ComponentLookup {

        @Test
        @DisplayName("a player standing at a console resolves to a ship and a ship-local cell")
        void consoleLookup() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            WorldPoint standingAt = api.worldPointOfModelPoint(new ModelPoint(5.5, 8.5, 8.5));

            ShipHandle ship = api.locator().shipManagingChunkAt(api.dimension(), standingAt).orElseThrow();
            BlockCell cell = api.state().frameOf(ship).orElseThrow().toModel(standingAt).containingCell();

            assertEquals(new BlockCell(5, 8, 8), cell);
            assertTrue(api.blocks().sample(ship, cell).isAvailable());
        }

        @Test
        @DisplayName("the Ship API answers where, and the component registry answers what")
        void componentIdentityIsNotTheShipApisJob() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            BlockSample sample = api.blocks().sample(api.ship(), new BlockCell(5, 8, 8)).orElseThrow();
            assertEquals(new BlockCell(5, 8, 8), sample.cell());
            assertEquals(List.of("cell", "type", "solid"),
                    List.of(BlockSample.class.getRecordComponents()).stream()
                            .map(java.lang.reflect.RecordComponent::getName).toList(),
                    "a sample is a cell, a type, and whether it is solid — nothing about components");
        }
    }

    @Nested
    @DisplayName("atmosphere rebuild (Issues #27 and #28)")
    class AtmosphereRebuild {

        @Test
        @DisplayName("a structure change names a bounded region, so the rebuild never scans the ship")
        void rebuildIsRegionBounded() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            List<ShipStructureChange> seen = new ArrayList<>();
            api.blocks().addStructureListener(seen::add);

            api.blocks().commit(new BlockMutationPlan(api.ship(), new PlanId(5),
                    List.of(new BlockMutation.RemoveBlock(new BlockCell(3, 8, 8)))));

            assertEquals(1, seen.size());
            ShipStructureChange change = seen.get(0);
            assertEquals(StructureChangeKind.BLOCKS_REMOVED, change.kind());
            assertEquals(1L, change.region().cellCount());

            ShipResult<List<BlockSample>> samples = api.blocks().sampleRegion(api.ship(), change.region());
            assertEquals(1, samples.orElseThrow().size());
        }

        @Test
        @DisplayName("a region larger than the port's declared bound is refused rather than walked")
        void oversizedRegionRefused() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            long bound = api.blocks().maxSampleRegionCells();
            assertTrue(bound > 0L, "a bulk read port must declare its bound");

            int edge = (int) Math.cbrt((double) bound) + 8;
            BlockRegion tooLarge = BlockRegion.between(
                    new BlockCell(0, 0, 0), new BlockCell(edge, edge, edge));
            assertTrue(tooLarge.cellCount() > bound);
            assertEquals(FaultCode.REQUEST_TOO_LARGE,
                    api.blocks().sampleRegion(api.ship(), tooLarge).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an intersection query is bounded by an edge length, not by how many ships answer")
        void intersectionQueryIsBounded() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            double edge = api.locator().maxIntersectionEdgeMetres();
            WorldAabb sane = WorldAabb.around(api.dimension(), WorldPoint.ORIGIN, edge / 4.0);
            WorldAabb absurd = WorldAabb.around(api.dimension(), WorldPoint.ORIGIN, edge);

            assertTrue(api.locator().shipsIntersecting(sane).isAvailable());
            assertEquals(FaultCode.REQUEST_TOO_LARGE,
                    api.locator().shipsIntersecting(absurd).fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("warp transfer (Issue #43)")
    class WarpTransfer {

        @Test
        @DisplayName("a dimension change ends the incarnation, and the old handle stops working")
        void dimensionChangeSupersedesTheHandle() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle before = api.ship();
            assertTrue(api.state().kinematicsOf(before).isAvailable());

            api.simulateDimensionChange();

            assertEquals(FaultCode.EPOCH_SUPERSEDED,
                    api.state().kinematicsOf(before).fault().orElseThrow().code());

            ShipHandle after = api.directory().resolve(before.ship()).orElseThrow();
            assertTrue(after.supersedes(before));
            assertEquals("voidcraft:deep_space",
                    api.state().frameOf(after).orElseThrow().dimension().toString());
            assertEquals(api.currentDimension(), api.state().frameOf(after).orElseThrow().dimension());
        }

        @Test
        @DisplayName("the ship keys its state on one identity across the transfer")
        void identitySurvivesTheTransfer() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle before = api.ship();
            api.simulateDimensionChange();
            assertSame(before.ship(), api.directory().resolve(before.ship()).orElseThrow().ship());
        }

        @Test
        @DisplayName("a world query against the old dimension does not find the ship in the new one")
        void dimensionIsPartOfEveryWorldQuery() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            WorldPoint inside = api.worldPointOfModelPoint(new ModelPoint(3.5, 8.5, 8.5));
            assertEquals(Optional.of(api.ship()),
                    api.locator().shipManagingChunkAt(api.dimension(), inside));

            api.simulateDimensionChange();

            assertEquals(Optional.empty(), api.locator().shipManagingChunkAt(api.dimension(), inside));
        }
    }
}
