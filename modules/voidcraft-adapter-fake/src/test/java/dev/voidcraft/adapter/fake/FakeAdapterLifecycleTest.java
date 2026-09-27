package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.bridge.ShipPhysicsBridge;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases the shared suite deliberately leaves out, because they need the fixture to be driven
 * through a sequence rather than merely read.
 *
 * <p>Issue #7 lists "unload/split/reload race and stale-result rejection" among its required tests.
 * Those need a backend that can be told to unload, and a live server cannot be told that on demand —
 * ADR-0005 established that a Valkyrien Skies server never unloads a ship at all on the qualified
 * release. So they run here, against the fake, which drives the same {@code ShipPhysicsBridge} the
 * live adapter drives. The live harness covers the parts only a real server can show: a save and
 * restart, a real split, and two clients observing it.
 */
class FakeAdapterLifecycleTest {

    @Test
    @DisplayName("occupied count reports blocks rather than claim volume and refuses unloaded ships")
    void occupiedCountUsesResidentBlocks() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        ShipHandle handle = world.handleOf(ship);

        assertEquals(255, world.blocks().occupiedBlockCountOf(handle).orElseThrow());
        world.suspend(ship);
        assertTrue(world.blocks().occupiedBlockCountOf(handle).isEmpty());
    }

    private static FakeShipWorld worldWithOneShip() {
        return FakeShipWorld.withOnePlateShip();
    }

    private static ShipKey onlyShip(FakeShipWorld world) {
        return world.directory().activeShips().iterator().next().ship();
    }

    @Test
    @DisplayName("a physics result produced before an unload never reaches the game thread")
    void staleResultsAreRejectedAcrossAnUnload() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);

        world.simulatePhysicsTick(ship);
        world.suspend(ship);

        List<PhysicsResultFrame> delivered = new ArrayList<>();
        PhysicsDrainSummary summary =
                world.physics().drainResults(world.handleOf(ship), delivered::add);

        assertEquals(PhysicsDrainSummary.EMPTY, summary);
        assertEquals(List.of(), delivered,
                "a result produced under the previous incarnation must never touch domain state");
    }

    @Test
    @DisplayName("a physics result produced after an unload, by a listener that has not noticed, is harmless")
    void aListenerThatHasNotNoticedTheUnloadCannotCorruptTheReload() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        ShipPhysicsBridge.Incarnation heldByThePhysicsThread = world.bridgeOf(ship).incarnation();

        world.suspend(ship);
        world.reload(ship);

        // ADR-0002: Voidcraft never joins the physics thread, so a listener holding the old
        // incarnation keeps writing. Ownership, not a comparison, is what makes that harmless.
        world.bridgeOf(ship).acceptResult(
                heldByThePhysicsThread,
                world.resultFrameFor(ship, heldByThePhysicsThread.ship(), 1L),
                System.nanoTime());

        List<PhysicsResultFrame> delivered = new ArrayList<>();
        world.physics().drainResults(world.handleOf(ship), delivered::add);
        assertEquals(List.of(), delivered);
    }

    @Test
    @DisplayName("the result ring is bounded and reports what it dropped")
    void theResultRingIsBoundedAndCountsDrops() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);

        for (int index = 0; index < 40; index++) {
            world.simulatePhysicsTick(ship);
        }

        List<PhysicsResultFrame> delivered = new ArrayList<>();
        PhysicsDrainSummary summary =
                world.physics().drainResults(world.handleOf(ship), delivered::add);

        assertTrue(summary.delivered() > 0, "the ring must deliver what it kept");
        assertTrue(summary.droppedBySupersession() > 0,
                "forty results into a ring of eight must report drops; a starving bridge that looked"
                        + " identical to a healthy idle one is what the count exists to prevent");
        assertEquals(40, summary.delivered() + summary.droppedBySupersession(),
                "every result is either delivered or counted as dropped");
    }

    @Test
    @DisplayName("reloading a ship gives it a new handle and the old one stops working")
    void reloadSupersedesTheOldHandle() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        ShipHandle before = world.handleOf(ship);

        world.suspend(ship);
        world.reload(ship);
        ShipHandle after = world.handleOf(ship);

        assertNotEquals(before, after);
        assertTrue(after.supersedes(before));
        ShipResult<ShipFrame> stale = world.state().frameOf(before);
        assertFalse(stale.isAvailable());
        assertEquals(FaultCode.EPOCH_SUPERSEDED, stale.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("a suspended ship refuses commands with SHIP_NOT_LOADED, which is transient")
    void suspendedShipsRefuseWithATransientCode() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        world.suspend(ship);

        ShipResult<ShipHandle> resolved = world.directory().resolve(ship);
        assertFalse(resolved.isAvailable());
        assertEquals(FaultCode.SHIP_NOT_LOADED, resolved.fault().orElseThrow().code());
        assertEquals(ShipLifecycleState.SUSPENDED, world.directory().stateOf(ship).orElseThrow());
    }

    @Test
    @DisplayName("an unresolved split quarantines the ship, and a quarantine is not retryable")
    void anUnresolvedSplitQuarantines() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        world.unresolvedSplit(ship);

        assertEquals(ShipLifecycleState.MISSING, world.directory().stateOf(ship).orElseThrow());
        ShipResult<ShipHandle> resolved = world.directory().resolve(ship);
        assertEquals(FaultCode.SHIP_QUARANTINED, resolved.fault().orElseThrow().code());
        assertEquals(FaultClass.DEGRADED, FaultCode.SHIP_QUARANTINED.faultClass(),
                "a quarantined ship is not TRANSIENT: a caller obeying the taxonomy must stand down"
                        + " for it rather than retry it forever");
        assertEquals(Set.of(), world.directory().activeShips());
    }

    @Test
    @DisplayName("phase P0 quarantines a scaled ship before any phase can query the locator for it")
    void phaseZeroQuarantinesAScaledShipBeforeTheLocatorAnswers() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey scaled = world.addPlateShip(
                FakeShipWorld.OVERWORLD, new WorldPoint(4000, 70, 4000), 2.0);
        ShipFrame frame = world.frameOf(scaled);
        WorldPoint overTheShip = frame.toWorld(new BlockCell(4, 8, 4).centreInModel());

        // Before reconciliation the ship is ACTIVE and the locator answers for it. ADR-0006 D3 names
        // this window explicitly and makes closing it an obligation on Issue #7 rather than an
        // accident: "a ship must not be observed as ACTIVE at scale for a whole tick".
        assertTrue(world.locator().shipManagingChunkAt(frame.dimension(), overTheShip).isPresent(),
                "the window this test exists to close must be real, or the test proves nothing");
        assertEquals(FaultCode.UNSUPPORTED_SHIP_SCALE,
                world.state().frameOf(world.handleOf(scaled)).fault().orElseThrow().code());

        world.reconcileLifecycle();

        assertEquals(ShipLifecycleState.MISSING, world.directory().stateOf(scaled).orElseThrow());
        assertEquals(Optional.empty(),
                world.locator().shipManagingChunkAt(frame.dimension(), overTheShip),
                "a quarantined ship must have left the locator, which is D3's containment for the"
                        + " ports that have no fault channel");
    }

    @Test
    @DisplayName("a commit notifies structure listeners with the bounded region it changed")
    void commitPublishesABoundedStructureChange() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        List<ShipStructureChange> observed = new ArrayList<>();
        world.blocks().addStructureListener(observed::add);

        BlockCell cell = new BlockCell(4, 8, 4);
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(ship), new PlanId(1L), List.of(new BlockMutation.RemoveBlock(cell))))
                .orElseThrow();

        assertEquals(1, observed.size());
        ShipStructureChange change = observed.get(0);
        assertEquals(StructureChangeKind.BLOCKS_REMOVED, change.kind());
        assertTrue(change.region().contains(cell));
        assertEquals(1L, change.region().cellCount(),
                "a subscriber must be told which cells changed, not merely that something did");
        assertFalse(world.blocks().sample(world.handleOf(ship), cell).orElseThrow().solid());
    }

    @Test
    @DisplayName("a lifecycle listener sees every transition, with the epoch advancing each time")
    void lifecycleListenersSeeEveryTransition() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        List<ShipLifecycleTransition> observed = new ArrayList<>();
        world.lifecycle().addLifecycleListener(observed::add);

        world.suspend(ship);
        world.reload(ship);

        assertEquals(
                List.of(ShipLifecycleState.QUIESCING, ShipLifecycleState.SUSPENDED,
                        ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE),
                observed.stream().map(ShipLifecycleTransition::to).toList());
        for (ShipLifecycleTransition transition : observed) {
            assertTrue(transition.after().supersedes(transition.before()));
        }
        assertTrue(observed.get(0).runsLifecycleFence(),
                "leaving ACTIVE is what ADR-0002 runs the heavier fence for");
    }

    @Test
    @DisplayName("a region that is not resident is refused rather than loaded synchronously")
    void nonResidentRegionsAreRefused() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        world.markRegionNotResident(ship, true);

        // ADR-0002 G8 forbids blocking on I/O inside a tick, so "answering would require loading
        // chunks" has to be a refusal a caller handles rather than a stall nobody sees.
        assertEquals(FaultCode.REGION_NOT_RESIDENT,
                world.blocks().extentOf(world.handleOf(ship)).fault().orElseThrow().code());
        assertEquals(FaultCode.REGION_NOT_RESIDENT,
                world.blocks().sample(world.handleOf(ship), new BlockCell(4, 8, 4))
                        .fault().orElseThrow().code());
    }

    @Test
    @DisplayName("withholding the physics view is PHYSICS_VIEW_UNAVAILABLE, and the frame still reads")
    void aWithheldPhysicsViewDoesNotBlockTheTransform() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        world.withholdPhysicsView(ship, true);

        // ADR-0006 D4 splits frameOf from kinematicsOf precisely because they fail separately: a
        // consumer mapping a hit into ship-local space must not be blocked by a backend that has
        // not reported yet.
        assertTrue(world.state().frameOf(world.handleOf(ship)).isAvailable());
        assertEquals(FaultCode.PHYSICS_VIEW_UNAVAILABLE,
                world.state().kinematicsOf(world.handleOf(ship)).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("a ship in another dimension is not found by a query in this one")
    void dimensionsAreSeparate() {
        FakeShipWorld world = worldWithOneShip();
        ShipKey ship = onlyShip(world);
        ShipFrame before = world.frameOf(ship);
        WorldPoint overTheShip = before.toWorld(new BlockCell(4, 8, 4).centreInModel());
        assertTrue(world.locator().shipManagingChunkAt(before.dimension(), overTheShip).isPresent());

        world.moveToDimension(ship, FakeShipWorld.DEEP_SPACE, new WorldPoint(0, 512, 0));

        assertEquals(Optional.empty(),
                world.locator().shipManagingChunkAt(before.dimension(), overTheShip));
        assertEquals(FakeShipWorld.DEEP_SPACE, world.frameOf(ship).dimension());
    }
}
