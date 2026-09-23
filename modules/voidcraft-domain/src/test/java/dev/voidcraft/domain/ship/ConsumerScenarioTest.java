package dev.voidcraft.domain.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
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

            // Default 32x16x32 m box: y=8.5 sits just outside the dorsal face (half-extent 8).
            assertEquals(
                    ShieldRegion.DORSAL,
                    ShieldClassifier.classify(
                                    ShieldFieldGeometry.standard(),
                                    frame,
                                    impact,
                                    Optional.empty(),
                                    Optional.empty())
                            .orElseThrow()
                            .region());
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

            // Exact components, not merely a non-zero length. A reviewer pointed out that
            // `length() > 0` passes just as happily for an arm taken from the body anchor —
            // so the scenario that demonstrates wrench composition could not catch the bug in
            // the composition it demonstrates. Arm (0.5, 2, 6.5) crossed with (0, 0, -20000).
            ModelVector torque = published.wrench().torqueNewtonMetres();
            assertEquals(-40_000.0, torque.x(), 1.0e-9, "pitching moment about the centre of mass");
            assertEquals(10_000.0, torque.y(), 1.0e-9, "yawing moment");
            assertEquals(0.0, torque.z(), 1.0e-9, "no roll from a thrust in the ZX plane");
        }

        /**
         * The distinction D2 is proudest of, made observable.
         *
         * <p>A reviewer found that the fixture's centre of mass and its model anchor were the same
         * point, so every torque scenario passed identically for an implementation taking arms from
         * {@code frame.modelAnchor()} — the exact bug D2 warns about. They are different points
         * now, and this test fails if a caller uses the wrong one.
         */
        @Test
        @DisplayName("a torque arm taken from the body anchor instead of the centre of mass is wrong")
        void armMustComeFromTheCentreOfMass() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipKinematics kinematics = api.state().kinematicsOf(api.ship()).orElseThrow();
            ShipFrame frame = api.state().frameOf(api.ship()).orElseThrow();
            ModelPoint centreOfMass = kinematics.mass().centreOfMassInModel();

            assertNotEquals(frame.modelAnchor(), centreOfMass,
                    "the fixture must not let the two points coincide, or this test proves nothing");

            ModelPoint thruster = new ModelPoint(8.5, 8.5, 14.5);
            ModelVector thrust = new ModelVector(0, 0, -20_000);
            ModelVector correct = thruster.minus(centreOfMass).cross(thrust);
            ModelVector wrong = thruster.minus(frame.modelAnchor()).cross(thrust);

            assertNotEquals(correct, wrong);
            assertTrue(Math.abs(correct.x() - wrong.x()) > 1.0,
                    "using the anchor understates the pitching moment by "
                            + Math.abs(correct.x() - wrong.x()) + " N m");
        }

        @Test
        @DisplayName("a force through the centre of mass produces no torque, whatever the anchor is")
        void forceThroughCentreProducesNoTorque() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ModelPoint centreOfMass = api.state().kinematicsOf(api.ship())
                    .orElseThrow().mass().centreOfMassInModel();
            ModelVector force = new ModelVector(0, -500, 0);
            Wrench wrench = new Wrench(force, centreOfMass.minus(centreOfMass).cross(force));
            assertEquals(0.0, wrench.torqueNewtonMetres().length());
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

    /**
     * D3's scale rule, which a reviewer found was enforced nowhere.
     *
     * <p>Deleting the {@code isUnitScale} refusal outright left the entire suite green: no test
     * anywhere drove a scaled ship through a port. The rule that exists to prevent invisible wrong
     * hit mapping was itself invisible.
     */
    @Nested
    @DisplayName("a scaled ship is refused and then quarantined")
    class ScaledShipRefusal {

        @Test
        @DisplayName("every state-reading port refuses a scaled ship, not just the one that documents it")
        void everyStateReadRefuses() {
            ScenarioShipApi api = ScenarioShipApi.withScaledShip(2.0);
            ShipHandle ship = api.ship();

            assertEquals(FaultCode.UNSUPPORTED_SHIP_SCALE,
                    api.state().frameOf(ship).fault().orElseThrow().code());
            assertEquals(FaultCode.UNSUPPORTED_SHIP_SCALE,
                    api.state().kinematicsOf(ship).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("the refusal is fatal for the ship, so it is a quarantine and not a retry")
        void refusalIsFatal() {
            assertEquals(FaultClass.FATAL_FOR_SHIP, FaultCode.UNSUPPORTED_SHIP_SCALE.faultClass());
            assertFalse(FaultCode.UNSUPPORTED_SHIP_SCALE.faultClass().isRetryable());
        }

        @Test
        @DisplayName("once quarantined the ship leaves the locator, which has no fault channel of its own")
        void quarantineRemovesItFromTheLocator() {
            ScenarioShipApi api = ScenarioShipApi.withScaledShip(2.0);
            WorldPoint inside = api.worldPointOfModelPoint(new ModelPoint(3.5, 8.5, 8.5));
            assertEquals(Optional.of(api.ship()), api.locator().shipManagingChunkAt(api.dimension(), inside));

            api.quarantineForUnsupportedScale();

            assertEquals(ShipLifecycleState.MISSING, api.lifecycleState());
            assertEquals(Optional.empty(), api.locator().shipManagingChunkAt(api.dimension(), inside));
            assertEquals(FaultCode.SHIP_QUARANTINED,
                    api.directory().resolve(api.ship().ship()).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an unscaled ship is unaffected, so the refusal is about scale and nothing else")
        void unscaledShipIsUnaffected() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            assertTrue(api.state().frameOf(api.ship()).isAvailable());
            assertTrue(api.state().kinematicsOf(api.ship()).isAvailable());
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
            // Issue #130 added the fourth, and it is the only one that has ever been added. A
            // thruster's ship-local thrust axis comes from the way its block was placed, and the
            // discovery rule that authors the component is handed nothing but a sample — so
            // facing is raw placement geometry the platform already stores on the block, in the
            // same class as `solid`. Hardness, component identity, capability, health, and seal
            // behaviour are still not here and still belong to Issues #23, #9, and #28. This
            // list is the guard: adding to it must be a deliberate edit with a reason, not a
            // convenience somebody slipped past review.
            assertEquals(List.of("cell", "type", "solid", "facing"),
                    List.of(BlockSample.class.getRecordComponents()).stream()
                            .map(java.lang.reflect.RecordComponent::getName).toList(),
                    "a sample is a cell, a type, whether it is solid, and which way it was placed "
                            + "— nothing about components");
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
