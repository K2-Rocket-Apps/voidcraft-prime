package dev.voidcraft.domain.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The lifecycle sequences Issue #6 requires a review of: save and restart, reconnect, split and
 * merge, and stale physics results.
 *
 * <p>Each one is walked against the Ship API rather than argued about in prose, so the claim
 * "a handle taken before the transition stops working" is something that fails when it stops being
 * true.
 */
class LifecycleSequenceTest {

    private static List<ShipLifecycleTransition> record(ScenarioShipApi api) {
        List<ShipLifecycleTransition> seen = new ArrayList<>();
        api.lifecycle().addLifecycleListener(seen::add);
        return seen;
    }

    @Nested
    @DisplayName("save and restart")
    class SaveAndRestart {

        @Test
        @DisplayName("quiescing holds the ship until persistence acknowledges, then it suspends")
        void quiesceThenSuspend() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            List<ShipLifecycleTransition> seen = record(api);
            ShipHandle before = api.ship();

            api.simulateUnloadAndSuspend();

            assertEquals(
                    List.of(ShipLifecycleState.QUIESCING, ShipLifecycleState.SUSPENDED),
                    seen.stream().map(ShipLifecycleTransition::to).toList());
            assertEquals(LifecycleReason.PERSISTENCE_ACKNOWLEDGED, seen.get(1).reason());
            assertEquals(ShipLifecycleState.SUSPENDED, api.lifecycleState());
            assertEquals(FaultCode.EPOCH_SUPERSEDED,
                    api.state().kinematicsOf(before).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a suspended ship refuses commands as SHIP_NOT_LOADED, not as an unknown ship")
        void suspendedIsNotUnknown() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipKey key = api.ship().ship();
            api.simulateUnloadAndSuspend();

            assertEquals(FaultCode.SHIP_NOT_LOADED, api.directory().resolve(key).fault().orElseThrow().code());
            assertEquals(ShipLifecycleState.SUSPENDED, api.directory().stateOf(key).orElseThrow());
        }

        @Test
        @DisplayName("a reloaded ship is DISCOVERED until a real index build publishes")
        void discoveredGatesOnIndexBuild() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipKey key = api.ship().ship();
            api.simulateUnloadAndSuspend();
            List<ShipLifecycleTransition> seen = record(api);

            api.simulateReload();

            assertEquals(
                    List.of(ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE),
                    seen.stream().map(ShipLifecycleTransition::to).toList());
            assertEquals(LifecycleReason.INDEX_BUILD_PUBLISHED, seen.get(1).reason());
            assertEquals(FaultCode.LIFECYCLE_BUSY, ShipLifecycleState.DISCOVERED.commandRefusal());
            assertTrue(api.directory().resolve(key).isAvailable());
        }

        @Test
        @DisplayName("identity survives the whole round trip and the epoch never goes backwards")
        void identitySurvivesButEpochAdvances() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle before = api.ship();
            api.simulateUnloadAndSuspend();
            api.simulateReload();
            ShipHandle after = api.directory().resolve(before.ship()).orElseThrow();

            assertEquals(before.ship(), after.ship());
            assertTrue(after.supersedes(before));
        }
    }

    @Nested
    @DisplayName("reconnect and player proximity")
    class Reconnect {

        @Test
        @DisplayName("nothing in the lifecycle model can be triggered by players being far away")
        void noProximityDrivenLifecycle() {
            assertTrue(Stream.of(LifecycleReason.values())
                    .map(reason -> reason.name().toLowerCase(Locale.ROOT))
                    .noneMatch(name -> name.contains("player") || name.contains("distance")
                            || name.contains("nearby") || name.contains("range")),
                    "ADR-0005 D4.1 forbids assuming a ship stops being tracked because nobody is near it");
        }

        @Test
        @DisplayName("a ship stays ACTIVE and keeps its handle when nobody interacts with it")
        void idleShipDoesNotMove() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            List<ShipLifecycleTransition> seen = record(api);
            ShipHandle before = api.ship();

            api.advanceTick();
            api.advanceTick();

            assertEquals(List.of(), seen);
            assertEquals(before, api.ship());
            assertTrue(api.state().kinematicsOf(before).isAvailable());
        }
    }

    @Nested
    @DisplayName("split and merge")
    class SplitAndMerge {

        @Test
        @DisplayName("a connectivity hint only starts a bounded reconciliation; it decides nothing")
        void hintStartsReconciliation() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            List<ShipLifecycleTransition> seen = record(api);

            api.simulateUnresolvedSplit();

            assertEquals(LifecycleReason.IDENTITY_CHANGE_HINT, seen.get(0).reason());
            assertEquals(ShipLifecycleState.RECONCILING, seen.get(0).to());
            assertEquals(FaultCode.LIFECYCLE_BUSY, ShipLifecycleState.RECONCILING.commandRefusal());
        }

        @Test
        @DisplayName("a reconciliation that never completes hits its deadline and quarantines")
        void deadlineQuarantines() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            List<ShipLifecycleTransition> seen = record(api);

            api.simulateUnresolvedSplit();

            assertEquals(LifecycleReason.RECONCILIATION_DEADLINE_EXPIRED, seen.get(1).reason());
            assertEquals(ShipLifecycleState.MISSING, api.lifecycleState());
        }

        @Test
        @DisplayName("the fence runs exactly once, on the departure from ACTIVE")
        void fenceRunsOnceOnDeparture() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            List<ShipLifecycleTransition> seen = record(api);

            api.simulateUnresolvedSplit();

            assertEquals(List.of(true, false),
                    seen.stream().map(ShipLifecycleTransition::runsLifecycleFence).toList());
        }

        @Test
        @DisplayName("an undeclared transition cannot be constructed, so it cannot be taken silently")
        void undeclaredTransitionRefused() {
            ShipHandle before = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
            ShipHandle after = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL.next());
            assertThrows(IllegalArgumentException.class, () -> new ShipLifecycleTransition(
                    before, after, ShipLifecycleState.SUSPENDED, ShipLifecycleState.ACTIVE,
                    LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(1)));
        }

        @Test
        @DisplayName("a transition that does not bump the epoch cannot be constructed either")
        void epochMustMove() {
            ShipHandle same = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
            assertThrows(IllegalArgumentException.class, () -> new ShipLifecycleTransition(
                    same, same, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                    LifecycleReason.ABSENT_FROM_LOADED_SET, new TickStamp(1)));
        }
    }

    @Nested
    @DisplayName("stale physics results")
    class StalePhysicsResults {

        private PhysicsResultFrame resultFor(ScenarioShipApi api, ShipHandle ship, long physTickIndex) {
            return new PhysicsResultFrame(ship, 1L, ActuatorGeneration.INITIAL, new ShipKinematics(
                    ship,
                    api.currentFrame(),
                    new MassProperties(1000.0, ModelPoint.ORIGIN),
                    WorldVector.ZERO,
                    WorldVector.ZERO,
                    physTickIndex));
        }

        @Test
        @DisplayName("the fence discards frames queued before the departure, in the tick that notices it")
        void fenceDiscardsQueuedFrames() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle before = api.ship();
            api.enqueuePhysicsResult(resultFor(api, before, 500));

            api.simulateDimensionChange();

            List<PhysicsResultFrame> drained = new ArrayList<>();
            assertEquals(PhysicsDrainSummary.EMPTY, api.physics().drainResults(api.ship(), drained::add));
            assertEquals(List.of(), drained);
        }

        @Test
        @DisplayName("a frame from a superseded incarnation carries everything R3 needs to reject it")
        void staleFrameIsIdentifiable() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            ShipHandle before = api.ship();
            PhysicsResultFrame stale = resultFor(api, before, 500);
            api.simulateDimensionChange();

            assertTrue(api.ship().supersedes(stale.ship()));
            assertFalse(stale.ship().equals(api.ship()));
        }

        @Test
        @DisplayName("a drain reports the frames the bounded ring discarded rather than hiding them")
        void droppedFramesAreCounted() {
            ScenarioShipApi api = ScenarioShipApi.withOneQuarterTurnedShip();
            api.enqueuePhysicsResult(resultFor(api, api.ship(), 501));
            api.dropOnePhysicsResult();

            PhysicsDrainSummary summary = api.physics().drainResults(api.ship(), frame -> { });

            assertEquals(1, summary.delivered());
            assertEquals(1, summary.droppedBySupersession());
        }

        @Test
        @DisplayName("a stale query fault is transient, so a caller retries rather than quarantining")
        void staleFaultsAreTransient() {
            assertEquals(FaultClass.TRANSIENT, FaultCode.EPOCH_SUPERSEDED.faultClass());
            assertEquals(FaultClass.TRANSIENT, FaultCode.SNAPSHOT_STALE.faultClass());
            assertEquals(FaultClass.TRANSIENT, FaultCode.PHYSICS_VIEW_UNAVAILABLE.faultClass());
        }
    }
}
