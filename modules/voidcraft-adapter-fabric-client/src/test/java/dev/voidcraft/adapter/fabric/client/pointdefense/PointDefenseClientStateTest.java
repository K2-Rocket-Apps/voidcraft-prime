package dev.voidcraft.adapter.fabric.client.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.weapon.WeaponFireClientState;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseFirePacket;
import dev.voidcraft.adapter.fabric.weapon.WeaponFireBroadcast;
import dev.voidcraft.adapter.vs.client.pointdefense.PointDefenseGeometry;
import dev.voidcraft.client.pointdefense.PointDefenseBurst;
import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The client half of the point-defense fire channel, exercised across the real wire format and
 * applied to the same static stores {@code PointDefenseClientNetworking} feeds from the Fabric
 * receiver.
 *
 * <p>The Fabric registration itself is not driven here: it needs a running Minecraft client, the
 * same reason {@code ProjectileClientStateTest} gives for its own. What is proved is that the store
 * the receiver feeds holds what the wire carried, that it never throws on what a newer server might
 * send, and — the requirement Issue #156 states outright — that a busy point-defense array cannot
 * evict a main-battery beam.
 */
class PointDefenseClientStateTest {

    /** A shipyard-scale mount cell, because model space is not small in production. */
    private static final int CELL_X = -28_669_955;
    private static final int CELL_Y = 64;
    private static final int CELL_Z = 1_200;

    @BeforeEach
    void resetSharedStores() {
        PointDefenseClientState.reset();
        WeaponFireClientState.reset();
    }

    private static PointDefenseFirePacket.Shot shot(int outcomeOrdinal) {
        return new PointDefenseFirePacket.Shot(CELL_X, CELL_Y, CELL_Z, 0.0, 0.0, 40.0, outcomeOrdinal);
    }

    private static PointDefenseFirePacket.Payload overTheWire(long shipId, List<PointDefenseFirePacket.Shot> shots) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        PointDefenseFirePacket.write(buf, new PointDefenseFirePacket.Payload(shipId, shots));
        return PointDefenseFirePacket.read(buf);
    }

    @Test
    @DisplayName("a volley that crossed the real wire lands in the client's burst store, mount and target intact")
    void aVolleyFromTheWireIsHeldClientSide() {
        int accepted = PointDefenseClientState.acceptVolley(
                overTheWire(77L, List.of(shot(InterceptOutcome.HIT.ordinal()))));

        assertEquals(1, accepted);
        PointDefenseBurst burst =
                PointDefenseClientState.tracers().bursts(PointDefenseClientState.tick()).get(0);
        assertEquals(77L, burst.shipId());
        assertEquals(new ModelPoint(CELL_X + 0.5, CELL_Y + 0.5, CELL_Z + 0.5), burst.origin(),
                "the shot is fired from the centre of the mount's cell, exactly, at shipyard scale");
        assertEquals(new ModelPoint(CELL_X + 0.5, CELL_Y + 0.5, CELL_Z + 40.5), burst.target());
    }

    @Test
    @DisplayName("the committed outcome is drawn as committed: a hit converges, a miss does not")
    void theCommittedOutcomeIsDrawnAsCommitted() {
        PointDefenseClientState.acceptVolley(overTheWire(1L, List.of(
                shot(InterceptOutcome.HIT.ordinal()), shot(InterceptOutcome.MISS.ordinal()))));

        List<PointDefenseBurst> bursts = PointDefenseClientState.tracers().bursts(PointDefenseClientState.tick());
        assertEquals(2, bursts.size());
        assertTrue(bursts.get(0).hit());
        assertFalse(bursts.get(1).hit());
    }

    @Test
    @DisplayName("an outcome from a newer server drops that one shot and keeps the rest of the volley")
    void anUnknownOutcomeDropsOnlyItsShot() {
        int accepted = PointDefenseClientState.acceptVolley(overTheWire(1L, List.of(
                shot(InterceptOutcome.HIT.ordinal()),
                shot(200),
                shot(InterceptOutcome.MISS.ordinal()))));

        assertEquals(2, accepted, "the unrecognised shot names nothing this client can draw");
        assertEquals(2, PointDefenseClientState.tracers().activeCount(PointDefenseClientState.tick()));
    }

    @Test
    @DisplayName("a shot no mount can fire is dropped rather than drawn, and is not counted")
    void anUndrawableShotIsNotCounted() {
        double past = PointDefenseTracerStyle.MAX_SHOT_RANGE_METRES + 8.0;
        int accepted = PointDefenseClientState.acceptVolley(overTheWire(1L, List.of(
                new PointDefenseFirePacket.Shot(0, 0, 0, 0.0, 0.0, past, InterceptOutcome.HIT.ordinal()))));

        assertEquals(0, accepted);
        assertEquals(0, PointDefenseClientState.tracers().activeCount(PointDefenseClientState.tick()));
    }

    @Test
    @DisplayName("a burst ages on the client's own clock, and reset drops the lot")
    void aBurstAgesAndResetDropsIt() {
        PointDefenseClientState.acceptVolley(overTheWire(1L, List.of(shot(InterceptOutcome.HIT.ordinal()))));
        long life = PointDefenseClientState.tracers().bursts(PointDefenseClientState.tick()).get(0).lifetimeTicks();

        for (long tick = 0; tick < life; tick++) {
            PointDefenseClientState.advanceTick();
        }
        assertEquals(0, PointDefenseClientState.tracers().activeCount(PointDefenseClientState.tick()));

        PointDefenseClientState.acceptVolley(overTheWire(1L, List.of(shot(InterceptOutcome.HIT.ordinal()))));
        PointDefenseClientState.reset();
        assertEquals(0, PointDefenseClientState.tracers().activeCount(PointDefenseClientState.tick()));
    }

    /** Beams are identified by a ship id no point-defense volley in this file uses. */
    private static final long BEAM_SHIP_BASE = 1_000L;

    private static List<Long> beamShipIds() {
        return WeaponFireClientState.effects().tracers(WeaponFireClientState.tick()).stream()
                .map(tracer -> tracer.shipId())
                .sorted()
                .toList();
    }

    @Test
    @DisplayName("a point-defense array firing flat out cannot evict a single main-battery beam")
    void aBusyArrayCannotEvictABeam() {
        // A full store of beams: every slot the main battery has, each with its own identity.
        List<Long> expected = new ArrayList<>();
        for (int beam = 0; beam < WeaponTracerStyle.MAX_ACTIVE_TRACERS; beam++) {
            WeaponFireClientState.effects().accept(
                    BEAM_SHIP_BASE + beam, new ModelPoint(0, 0, 0), new ModelPoint(5, 0, 0), true,
                    WeaponKind.BEAM.ordinal(), WeaponFireClientState.tick());
            expected.add(BEAM_SHIP_BASE + beam);
        }
        assertEquals(expected, beamShipIds());

        // Ten times the point-defense cap, delivered as full volleys the way a real array would.
        int shotsToFlood = PointDefenseTracerStyle.MAX_ACTIVE_BURSTS * 10;
        for (int sent = 0; sent < shotsToFlood; sent += PointDefenseFirePacket.MAX_SHOTS) {
            List<PointDefenseFirePacket.Shot> volley = new ArrayList<>();
            for (int i = 0; i < PointDefenseFirePacket.MAX_SHOTS; i++) {
                volley.add(shot(InterceptOutcome.MISS.ordinal()));
            }
            PointDefenseClientState.acceptVolley(overTheWire(1L, volley));
        }

        // The identities, not just the count: a store that evicted every beam and refilled itself with
        // point-defense entries would still be full, and a count alone would call that a pass.
        assertEquals(expected, beamShipIds(), "every original beam must still be there, and no other");
        assertEquals(PointDefenseTracerStyle.MAX_ACTIVE_BURSTS,
                PointDefenseClientState.tracers().activeCount(PointDefenseClientState.tick()),
                "and the point-defense store must have filled to its own cap, not somebody else's");
    }

    @Test
    @DisplayName("a burst of beams cannot evict point-defense bursts either: the budgets are separate both ways")
    void beamsCannotEvictBurstsEither() {
        PointDefenseClientState.acceptVolley(overTheWire(1L, List.of(shot(InterceptOutcome.HIT.ordinal()))));

        for (int beam = 0; beam < WeaponTracerStyle.MAX_ACTIVE_TRACERS * 4; beam++) {
            WeaponFireClientState.effects().accept(
                    beam, new ModelPoint(0, 0, 0), new ModelPoint(5, 0, 0), true,
                    WeaponKind.BEAM.ordinal(), WeaponFireClientState.tick());
        }

        assertEquals(1, PointDefenseClientState.tracers().activeCount(PointDefenseClientState.tick()));
    }

    @Test
    @DisplayName("the geometry's culling radius is the broadcast interest radius, "
            + "so nothing is drawn a server never announced")
    void theCullingRadiusIsTheBroadcastRadius() {
        assertEquals(WeaponFireBroadcast.INTEREST_RADIUS_METRES, PointDefenseGeometry.CULL_BEYOND_METRES);
    }
}
