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
        @DisplayName("a plan that mutates one cell twice is refused, because its outcome would depend on order")
        void duplicateCellRefused() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                    () -> new BlockMutationPlan(api.ship(), new PlanId(6), List.of(
                            new BlockMutation.RemoveBlock(new BlockCell(3, 8, 8)),
                            new BlockMutation.SetBlock(new BlockCell(3, 8, 8),
                                    new BlockTypeId("minecraft", "cobblestone")))));
            assertTrue(thrown.getMessage().contains("more than once"));
        }

        @Test
        @DisplayName("the region a plan dirties is the smallest box containing every cell it touches")
        void affectedRegionIsTight() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            BlockMutationPlan plan = new BlockMutationPlan(api.ship(), new PlanId(7), List.of(
                    new BlockMutation.RemoveBlock(new BlockCell(3, 8, 8)),
                    new BlockMutation.RemoveBlock(new BlockCell(5, 8, 11))));
            assertEquals(BlockRegion.between(new BlockCell(3, 8, 8), new BlockCell(5, 8, 11)),
                    plan.affectedRegion());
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

    /**
     * The scenario a reviewer found missing, and the capability it forced into the API.
     *
     * <p>ADR-0002 gates {@code DISCOVERED -> ACTIVE} on an index build actually publishing, and
     * ADR-0005 O4 observed a ship loaded at server start with no player nearby and no structure
     * events to accumulate from. So a rehydrated ship must be read from scratch — and until
     * {@code extentOf} existed, nothing in the API said where to start reading. Every consumer that
     * builds derived state would have had to be handed a region out of band, which is how an API
     * gets reached around.
     */
    @Nested
    @DisplayName("index build on a rehydrated ship (Issues #9, #10, #28)")
    class IndexBuild {

        @Test
        @DisplayName("a newly discovered ship reports where its blocks are")
        void extentIsAvailable() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            BlockRegion extent = api.blocks().extentOf(api.ship()).orElseThrow();
            assertEquals(new BlockCell(0, 8, 0), extent.min());
            assertEquals(new BlockCell(15, 8, 15), extent.max());
            assertEquals(16L * 16L, extent.cellCount());
        }

        @Test
        @DisplayName("an index build walks the extent in bounded pieces and never asks for it whole")
        void indexBuildIsBounded() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle ship = api.ship();
            BlockRegion extent = api.blocks().extentOf(ship).orElseThrow();
            long budget = api.blocks().maxSampleRegionCells();

            int solid = 0;
            long largestRequest = 0;
            for (List<BlockSample> slice : sliceAndSample(api, ship, extent, budget)) {
                largestRequest = Math.max(largestRequest, slice.size());
                for (BlockSample sample : slice) {
                    if (sample.solid()) {
                        solid++;
                    }
                }
            }

            assertEquals(256, solid, "the fixture is a 16x16 plate");
            assertTrue(largestRequest <= budget,
                    "no single request may exceed the bound the port publishes");
        }

        @Test
        @DisplayName("the extent survives a save and restart, so the rebuild starts from the same place")
        void extentSurvivesReload() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            BlockRegion before = api.blocks().extentOf(api.ship()).orElseThrow();
            api.simulateUnloadAndSuspend();
            api.simulateReload();
            assertEquals(before, api.blocks().extentOf(api.ship()).orElseThrow());
        }

        @Test
        @DisplayName("a suspended ship reports no extent, because there is nothing loaded to measure")
        void extentRefusedWhileSuspended() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle before = api.ship();
            api.simulateUnloadAndSuspend();
            assertEquals(FaultCode.EPOCH_SUPERSEDED,
                    api.blocks().extentOf(before).fault().orElseThrow().code());
        }

        /** Split a region into slices no larger than the port's bound, and sample each. */
        private List<List<BlockSample>> sliceAndSample(
                ScenarioShipApi api, ShipHandle ship, BlockRegion extent, long budget) {
            List<List<BlockSample>> slices = new ArrayList<>();
            long rowCells = (long) (extent.max().x() - extent.min().x() + 1)
                    * (extent.max().z() - extent.min().z() + 1);
            int layersPerSlice = (int) Math.max(1L, budget / Math.max(1L, rowCells));
            for (int y = extent.min().y(); y <= extent.max().y(); y += layersPerSlice) {
                int top = Math.min(extent.max().y(), y + layersPerSlice - 1);
                BlockRegion slice = BlockRegion.between(
                        new BlockCell(extent.min().x(), y, extent.min().z()),
                        new BlockCell(extent.max().x(), top, extent.max().z()));
                slices.add(api.blocks().sampleRegion(ship, slice).orElseThrow());
            }
            return slices;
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
            // Equality, not identity: a real implementation that rebuilt an equal key from
            // persistence must pass this, and assertSame would only have passed because the
            // test double happens to reuse one object.
            assertEquals(before.ship(), api.directory().resolve(before.ship()).orElseThrow().ship());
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
