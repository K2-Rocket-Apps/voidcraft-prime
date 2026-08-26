package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #31 acceptance criterion 7's second half: a client that leaves and returns while the ship
 * is still converging does not end up with duplicated, lost, or corrupted outcomes.
 *
 * <p>{@link CascadeAuthorityTest} covers the first half — save, restart, and an idempotent restore.
 * That half is about the server's own state surviving a lifecycle epoch. This one is about the
 * delivery cursor: a reconnecting observer's transport version restarts at one, and the retained
 * state on the other end of the wire has to be cleared for that to be an improvement rather than a
 * silent freeze.
 *
 * <p>Every case runs against a client that never left, because "the reconnected client is correct"
 * means nothing without something correct to compare it to.
 */
class CascadeReconnectTest {

    @Test
    @DisplayName("a client that drops mid-convergence and returns ends up holding what it never left")
    void aReconnectedClientConvergesOnTheSameStateAsOneThatStayed() {
        CascadeClients clients = new CascadeClients();
        clients.afterBreach(0, rig -> rig.disconnect(CascadeClients.DAMAGE_CONTROL_ACTOR));
        clients.afterBreach(6, rig -> rig.reconnect(CascadeClients.DAMAGE_CONTROL_ACTOR));
        CascadeRun run = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        assertTrue(run.detonated(), "the run must have landed a shot");
        assertTrue(clients.breachTick() >= 0,
                "and the breach must have reached an entitled client, or nothing was scheduled");

        CascadeClients.Client returned = clients.damageControl();
        CascadeClients.Client stayed = clients.client(CascadeClients.RELIEF_ACTOR);

        assertTrue(returned.connections() > 1, "the chief must really have reconnected");
        assertEquals(1, stayed.connections(), "and the relief must really have stayed");

        DecompressionShipProjection afterReturn = returned.decompressionState().orElseThrow();
        DecompressionShipProjection continuous = stayed.decompressionState().orElseThrow();
        assertEquals(
                contentOf(continuous),
                contentOf(afterReturn),
                "everything except the per-connection transport version must match exactly");
        assertNotEquals(continuous.stateVersion(), afterReturn.stateVersion(),
                "and the transport version must differ, because the reconnect restarted the cursor");
    }

    @Test
    @DisplayName("nothing is applied twice: every delivery a client accepts is a real change")
    void noDeliveryIsAppliedTwice() {
        CascadeClients clients = new CascadeClients();
        clients.afterBreach(0, rig -> rig.disconnect(CascadeClients.DAMAGE_CONTROL_ACTOR));
        clients.afterBreach(6, rig -> rig.reconnect(CascadeClients.DAMAGE_CONTROL_ACTOR));
        CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        CascadeClients.Client chief = clients.damageControl();
        assertTrue(clients.breachTick() >= 0,
                "the schedule is anchored on the breach; without one nothing was ever scheduled");
        assertEquals(2, chief.connections(),
                "and this case is about a reconnect, so one must have happened");

        CascadeClients.Replay replay = chief.decompressionReplay();
        assertTrue(replay.accepted() > 0, "the client must have applied something");
        assertTrue(replay.accepted() > chief.packetsInTickRange(-1, clients.breachTick()),
                "including deliveries from after it came back, not only the ones before it left");
        assertEquals(0, replay.rejected(),
                "and must never have been queued a version it had already applied");
        assertEquals(
                chief.decompressionPacketsReceived(),
                replay.accepted() + replay.rejected() + replay.cleared(),
                "every queued packet must be accounted for on the client");
    }

    @Test
    @DisplayName("nothing is lost while away: the returning client is resynchronised, not patched")
    void theReturningClientIsSentAWholeSnapshot() {
        CascadeClients clients = new CascadeClients();
        clients.afterBreach(0, rig -> rig.disconnect(CascadeClients.DAMAGE_CONTROL_ACTOR));
        clients.afterBreach(6, rig -> rig.reconnect(CascadeClients.DAMAGE_CONTROL_ACTOR));
        CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        CascadeClients.Client returned = clients.damageControl();
        assertEquals(2, returned.connections(), "the chief must have held exactly two connections");
        int from = clients.breachTick();
        int to = clients.breachTick() + 6;
        assertTrue(
                clients.client(CascadeClients.RELIEF_ACTOR).packetsInTickRange(from, to) > 0,
                "the window must be one in which the ship was actually changing, or 'queued"
                        + " nothing while away' is a claim about a quiet ship");
        assertEquals(0, returned.packetsInTickRange(from, to),
                "and across that same busy window the disconnected client is queued nothing");

        DecompressionShipProjection firstBack = returned.firstStateOnConnection(1).orElseThrow();
        assertEquals(1L, firstBack.stateVersion(),
                "the first thing it is sent back must be a fresh cursor, not a delta");
        assertEquals(
                clients.client(CascadeClients.RELIEF_ACTOR)
                        .decompressionStateAt(returned.firstArrivalOnConnection(1))
                        .orElseThrow()
                        .topologyVersion(),
                firstBack.topologyVersion(),
                "carrying the topology the ship was actually on, not merely some positive version");
        assertEquals(
                clients.client(CascadeClients.RELIEF_ACTOR)
                        .decompressionStateAt(returned.firstArrivalOnConnection(1))
                        .map(CascadeReconnectTest::contentOf)
                        .orElseThrow(),
                contentOf(firstBack),
                "and that snapshot must describe the same ship the client that stayed was holding");
    }

    @Test
    @DisplayName("the client-side clear is load-bearing: without it the resynchronisation is refused")
    void withoutTheDisconnectClearTheResyncWouldBeRejectedAsStale() {
        CascadeClients clients = new CascadeClients();
        clients.afterBreach(0, rig -> rig.disconnect(CascadeClients.DAMAGE_CONTROL_ACTOR));
        clients.afterBreach(6, rig -> rig.reconnect(CascadeClients.DAMAGE_CONTROL_ACTOR));
        CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        CascadeClients.Client chief = clients.damageControl();
        CascadeClients.Replay honest = chief.decompressionReplay();
        CascadeClients.Replay forgetful = chief.decompressionReplayWithoutConnectionReset();

        assertEquals(0, honest.rejected(), "the shipped client accepts its resynchronisation");
        assertTrue(forgetful.rejected() > 0,
                "a client that kept its pre-disconnect version would refuse the same bytes as stale");

        // The damage is an interval, not a permanent freeze: the reconnected cursor climbs, so a
        // forgetful client eventually passes its own stale version and starts accepting again.
        // What it shows in the meantime is a ship that stopped changing when it dropped, and that
        // is the window this assertion pins.
        int resyncTick = chief.firstArrivalOnConnection(1);
        assertNotEquals(
                chief.decompressionStateAt(resyncTick).map(CascadeReconnectTest::contentOf),
                chief.decompressionStateAtWithoutConnectionReset(resyncTick)
                        .map(CascadeReconnectTest::contentOf),
                "so on the tick it is resynchronised the two clients must disagree about the ship");
    }

    @Test
    @DisplayName("a client that joins after the cascade is sent the current ship, not the history")
    void aLateJoinerIsSentTheCurrentStateInOneDelivery() {
        CascadeClients clients = new CascadeClients();
        clients.afterBreach(8, rig -> rig.reconnect(CascadeClients.LATE_ACTOR));
        CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, clients);

        CascadeClients.Client late = clients.client(CascadeClients.LATE_ACTOR);
        CascadeClients.Client stayed = clients.client(CascadeClients.RELIEF_ACTOR);

        assertTrue(late.decompressionPacketsReceived() > 0, "the late joiner must be sent the ship");
        assertTrue(
                late.decompressionPacketsReceived() < stayed.decompressionPacketsReceived(),
                "but fewer packets than the client that watched the whole thing happen");

        DecompressionShipProjection first = late.decodedStates().get(0);
        assertEquals(1L, first.stateVersion(), "its cursor starts at one, like any new observer");
        assertEquals(
                stayed.decompressionStateAt(late.firstArrivalOnConnection(0))
                        .orElseThrow()
                        .topologyVersion(),
                first.topologyVersion(),
                "and its very first frame already carries the topology the ship is on right now,"
                        + " which is the whole difference between a resync and a replay of history");
        assertEquals(
                contentOf(stayed.decompressionState().orElseThrow()),
                contentOf(late.decompressionState().orElseThrow()),
                "by the end of the run it holds exactly what the client that never left holds");
    }

    /**
     * One projection with its per-connection transport version removed.
     *
     * <p>Two clients that have been connected for different lengths of time are legitimately on
     * different cursor numbers while describing the identical ship. Zeroing that one field compares
     * everything else exactly, which is a stronger check than naming the fields to compare.
     *
     * @param projection the projection to normalise
     * @return the same projection with {@code stateVersion} zeroed
     */
    private static DecompressionShipProjection contentOf(DecompressionShipProjection projection) {
        return new DecompressionShipProjection(
                projection.available(),
                0L,
                projection.topologyVersion(),
                projection.degraded(),
                projection.degradeReason(),
                projection.sources(),
                projection.bulkheads(),
                projection.tasks(),
                projection.affectedEntityCount(),
                projection.omittedSourceCount(),
                projection.omittedBulkheadCount(),
                projection.omittedTaskCount(),
                projection.workBudgetExhausted());
    }
}
