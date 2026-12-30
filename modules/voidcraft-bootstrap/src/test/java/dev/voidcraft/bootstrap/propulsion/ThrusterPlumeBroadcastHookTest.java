package dev.voidcraft.bootstrap.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumeBroadcast;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The parts of the plume hook that decide what burns and who is told, without a running server. */
class ThrusterPlumeBroadcastHookTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7L), ShipEpoch.INITIAL);
    private static final ModelPoint ANCHOR = ModelPoint.ORIGIN;
    /** A long hull: her stern is further from her centre than the interest radius. */
    private static final ShipFrame LIVE = new ShipFrame(new DimensionKey("minecraft", "overworld"), ANCHOR,
            new WorldPoint(0, 100, 0), Rotation.IDENTITY, 1);
    private static final ActuatorPlumeSample BOW = ActuatorPlumeSample.of(new ModelPoint(0, 0, 150),
            new ModelVector(0, 0, -1), ActuatorClass.MANEUVERING_THRUSTER, 0.5, false);
    private static final ActuatorPlumeSample STERN = ActuatorPlumeSample.of(new ModelPoint(0, 0, -300),
            new ModelVector(0, 0, 1), ActuatorClass.MAIN_ENGINE, 1.0, false);

    @Test
    @DisplayName("a solution from an earlier tick burns nothing: the ship it was solved for is not pushed by it")
    void aStaleSolutionBurnsNothing() {
        PropulsionSolution solved = solution(SHIP, 40L);

        assertEquals(Optional.of(solved),
                ThrusterPlumeBroadcastHook.current(Optional.of(solved), SHIP, new TickStamp(40L)));
        assertTrue(ThrusterPlumeBroadcastHook.current(Optional.of(solved), SHIP, new TickStamp(41L)).isEmpty(),
                "a ship whose solve failed this tick keeps her last solution, and no thrust of it");
        assertTrue(ThrusterPlumeBroadcastHook.current(Optional.of(solved),
                new ShipHandle(SHIP.ship(), SHIP.epoch().next()), new TickStamp(40L)).isEmpty());
        assertTrue(ThrusterPlumeBroadcastHook.current(Optional.empty(), SHIP, new TickStamp(40L)).isEmpty());
    }

    @Test
    @DisplayName("a cut is told to whoever stood by the engines that went out, however long the hull")
    void aCutReachesTheEnginesThatWentOut() {
        double[] sources = ThrusterPlumeBroadcastHook.interestSources(LIVE, List.of(), List.of(STERN), ANCHOR);

        assertTrue(ThrusterPlumeBroadcast.withinInterestOfAny(sources, 0, 100, -310), "beside her stern");
        assertTrue(ThrusterPlumeBroadcast.withinInterestOfAny(sources, 0, 100, 0), "beside her centre");
    }

    @Test
    @DisplayName("an engine cut while another burns on is told by the one that went out, too")
    void aPartialCutReachesTheEngineThatWentOut() {
        double[] sources = ThrusterPlumeBroadcastHook.interestSources(LIVE, List.of(BOW), List.of(BOW, STERN),
                ANCHOR);

        assertTrue(ThrusterPlumeBroadcast.withinInterestOfAny(sources, 0, 100, -310));
        assertTrue(ThrusterPlumeBroadcast.withinInterestOfAny(sources, 0, 100, 160));
        assertFalse(ThrusterPlumeBroadcast.withinInterestOfAny(
                ThrusterPlumeBroadcastHook.interestSources(LIVE, List.of(BOW), List.of(BOW), ANCHOR), 0, 100, -310),
                "the fixture's stern really is out of the bow's reach");
    }

    @Test
    @DisplayName("a ship that leaves the active set, or is retired, is let go with a cut")
    void leavingTheActiveSetReleases() {
        for (ShipLifecycleState to : List.of(ShipLifecycleState.QUIESCING, ShipLifecycleState.RECONCILING,
                ShipLifecycleState.MISSING, ShipLifecycleState.RETIRED)) {
            assertTrue(ThrusterPlumeBroadcastHook.releases(transition(ShipLifecycleState.ACTIVE, to)), "to " + to);
        }
        assertTrue(ThrusterPlumeBroadcastHook.releases(
                transition(ShipLifecycleState.SUSPENDED, ShipLifecycleState.RETIRED)));
        assertFalse(ThrusterPlumeBroadcastHook.releases(
                transition(ShipLifecycleState.RECONCILING, ShipLifecycleState.ACTIVE)));
        assertFalse(ThrusterPlumeBroadcastHook.releases(
                transition(ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE)));
    }

    private static ShipLifecycleTransition transition(ShipLifecycleState from, ShipLifecycleState to) {
        return new ShipLifecycleTransition(SHIP, new ShipHandle(SHIP.ship(), SHIP.epoch().next()), from, to,
                LifecycleReason.ABSENT_FROM_LOADED_SET, new TickStamp(1L));
    }

    private static PropulsionSolution solution(ShipHandle ship, long tick) {
        return new PropulsionSolution(ship, new TickStamp(tick), AccelerationRequest.ZERO, Wrench.ZERO,
                new ActuatorFeasibility(List.of(), Map.of()),
                new AllocationResult(Wrench.ZERO, Wrench.ZERO, Wrench.ZERO, List.of(), 1, AllocationOutcome.ACHIEVED),
                new ActuatorGeneration(1L));
    }
}
