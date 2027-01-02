package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.damage.PunchThroughPacket;
import dev.voidcraft.model.shield.ShieldHitSource;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What a client draws of a punch-through it is told of, and what it drops. */
class PunchThroughClientNetworkingTest {

    private static PunchThroughPacket.Payload payload(double strikeY, double hullZ, float share,
            ShieldHitSource source) {
        return new PunchThroughPacket.Payload(42L, 0.5, strikeY, 0.5, 0.5, 8.5, hullZ, share, source.wireId() & 0xFF,
                7L);
    }

    @Test
    @DisplayName("a torpedo or a missile with finite points and a share of 0 to 1 is drawn")
    void drawsWhatItIsTold() {
        assertEquals(Optional.of(ShieldHitSource.TORPEDO),
                PunchThroughClientNetworking.accepts(payload(14.5, 0.5, 0.75f, ShieldHitSource.TORPEDO)));
        assertEquals(Optional.of(ShieldHitSource.MISSILE),
                PunchThroughClientNetworking.accepts(payload(14.5, 0.5, 1.0f, ShieldHitSource.MISSILE)));
    }

    @Test
    @DisplayName("a point that is not finite, a share outside 0 to 1, or another source is dropped")
    void dropsTheRest() {
        assertTrue(PunchThroughClientNetworking.accepts(payload(Double.NaN, 0.5, 0.5f, ShieldHitSource.TORPEDO))
                .isEmpty());
        assertTrue(PunchThroughClientNetworking.accepts(
                payload(14.5, Double.POSITIVE_INFINITY, 0.5f, ShieldHitSource.TORPEDO)).isEmpty());
        assertTrue(PunchThroughClientNetworking.accepts(payload(14.5, 0.5, 1.01f, ShieldHitSource.TORPEDO))
                .isEmpty());
        assertTrue(PunchThroughClientNetworking.accepts(payload(14.5, 0.5, -0.01f, ShieldHitSource.TORPEDO))
                .isEmpty());
        assertTrue(PunchThroughClientNetworking.accepts(payload(14.5, 0.5, Float.NaN, ShieldHitSource.TORPEDO))
                .isEmpty());
        assertTrue(PunchThroughClientNetworking.accepts(payload(14.5, 0.5, 0.5f, ShieldHitSource.BEAM)).isEmpty());
        assertTrue(PunchThroughClientNetworking.accepts(new PunchThroughPacket.Payload(42L, 0.5, 14.5, 0.5, 0.5, 8.5,
                0.5, 0.5f, 200, 7L)).isEmpty(), "a source this build does not know");
    }
}
