package dev.voidcraft.bootstrap.pointdefense;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseFirePacket;
import dev.voidcraft.domain.pointdefense.PointDefenseVolleyEvent;
import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The decisions the server makes between a committed volley and the bytes that leave it.
 *
 * <p><b>Why this tests functions rather than {@code onVolley}.</b> Every send goes through
 * {@code PointDefenseFireBroadcast}, which needs a running {@code MinecraftServer} to enumerate
 * players — the constraint {@code ProjectileBroadcastHookTest}'s own javadoc records — so a plain
 * JVM test cannot observe a packet leaving the hook. What the hook <i>decides</i>, though, is all in
 * two package-private pure functions, and those are what is asserted.
 */
class PointDefenseFireBroadcastHookTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final TickStamp TICK = new TickStamp(5L);

    /** A shipyard-scale mount cell centre, because model space is not small in production. */
    private static final ModelPoint MOUNT = new ModelPoint(-28_669_955 + 0.5, 64.5, 1_200.5);

    private static PointDefenseVolleyEvent.Shot shot(ModelPoint origin, double dx, double dy, double dz,
            InterceptOutcome outcome) {
        return new PointDefenseVolleyEvent.Shot(
                origin, new ModelPoint(origin.x() + dx, origin.y() + dy, origin.z() + dz), outcome);
    }

    private static PointDefenseVolleyEvent volley(PointDefenseVolleyEvent.Shot... shots) {
        return new PointDefenseVolleyEvent(SHIP, List.of(shots), TICK);
    }

    @Test
    @DisplayName("a shot goes out as its mount's cell, the target's offset from it, and the outcome's ordinal")
    void aShotGoesOutAsCellOffsetAndOutcome() {
        PointDefenseFirePacket.Payload payload = PointDefenseFireBroadcastHook.payloadOf(
                77L, volley(shot(MOUNT, 3.0, -4.0, 40.0, InterceptOutcome.HIT))).orElseThrow();

        assertEquals(77L, payload.shipId(), "the client's identity for the ship, not the server's key");
        assertEquals(1, payload.shots().size());
        PointDefenseFirePacket.Shot sent = payload.shots().get(0);
        assertEquals(-28_669_955, sent.cellX());
        assertEquals(64, sent.cellY());
        assertEquals(1_200, sent.cellZ());
        assertEquals(3.0, sent.offsetX());
        assertEquals(-4.0, sent.offsetY());
        assertEquals(40.0, sent.offsetZ());
        assertEquals(InterceptOutcome.HIT.ordinal(), sent.outcomeOrdinal());
    }

    @Test
    @DisplayName("every committed outcome reaches the wire as its own ordinal")
    void everyOutcomeReachesTheWireAsItsOrdinal() {
        for (InterceptOutcome outcome : InterceptOutcome.values()) {
            PointDefenseFirePacket.Payload payload = PointDefenseFireBroadcastHook.payloadOf(
                    1L, volley(shot(MOUNT, 1.0, 0.0, 10.0, outcome))).orElseThrow();

            assertEquals(outcome.ordinal(), payload.shots().get(0).outcomeOrdinal(), outcome.toString());
        }
    }

    @Test
    @DisplayName("shots keep the order the domain announced them in")
    void shotsKeepTheirOrder() {
        PointDefenseFirePacket.Payload payload = PointDefenseFireBroadcastHook.payloadOf(
                1L, volley(
                        shot(new ModelPoint(0.5, 0.5, 0.5), 0, 0, 10, InterceptOutcome.HIT),
                        shot(new ModelPoint(1.5, 0.5, 0.5), 0, 0, 10, InterceptOutcome.MISS),
                        shot(new ModelPoint(2.5, 0.5, 0.5), 0, 0, 10, InterceptOutcome.HIT))).orElseThrow();

        assertEquals(List.of(0, 1, 2), payload.shots().stream().map(PointDefenseFirePacket.Shot::cellX).toList());
    }

    @Test
    @DisplayName("a shot whose target the wire cannot hold is dropped and the rest of the volley still goes")
    void anUnrepresentableShotIsDroppedNotTheVolley() {
        PointDefenseFirePacket.Payload payload = PointDefenseFireBroadcastHook.payloadOf(
                1L, volley(
                        shot(MOUNT, 1.0, 0.0, 10.0, InterceptOutcome.HIT),
                        shot(MOUNT, PointDefenseFirePacket.MAX_OFFSET_METRES + 100.0, 0.0, 0.0,
                                InterceptOutcome.MISS),
                        shot(MOUNT, 2.0, 0.0, 12.0, InterceptOutcome.MISS))).orElseThrow();

        assertEquals(2, payload.shots().size());
        assertEquals(1.0, payload.shots().get(0).offsetX());
        assertEquals(2.0, payload.shots().get(1).offsetX());
    }

    @Test
    @DisplayName("a volley in which nothing can ride the wire sends no packet at all, not an empty one")
    void aVolleyWithNothingDrawableIsNotSent() {
        double tooFar = PointDefenseFirePacket.MAX_OFFSET_METRES + 100.0;

        assertTrue(PointDefenseFireBroadcastHook.payloadOf(
                1L, volley(shot(MOUNT, tooFar, 0.0, 0.0, InterceptOutcome.HIT))).isEmpty());
    }

    @Test
    @DisplayName("the interest sources are the firing mounts' world positions, through the ship's own frame")
    void theSourcesAreTheMountsInWorldSpace() {
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                new ModelPoint(10, 0, 0), new WorldPoint(100, 50, 0), Rotation.IDENTITY, 1.0);
        PointDefenseVolleyEvent event = volley(
                shot(new ModelPoint(12.5, 0.5, 0.5), 0, 0, 10, InterceptOutcome.HIT),
                shot(new ModelPoint(8.5, 3.5, -2.5), 0, 0, 10, InterceptOutcome.MISS));

        double[] sources = PointDefenseFireBroadcastHook.sourcesOf(frame, event);

        assertArrayEquals(new double[] {102.5, 50.5, 0.5, 98.5, 53.5, -2.5}, sources, 1e-9);
    }
}
