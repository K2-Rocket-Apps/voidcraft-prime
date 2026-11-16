package dev.voidcraft.adapter.fabric.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

/** Issue #716: the flak turret's two wire forms. */
class FlakTurretPacketsTest {

    @Test
    void aShotRoundTrips() {
        FlakTurretPackets.Shot shot = new FlakTurretPackets.Shot(42L, -28_669_955, 64, 1_200, 2, 1, 0.6f, 0.8f, 0f,
                99L);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        FlakTurretPackets.write(buf, shot);
        assertEquals(shot, FlakTurretPackets.readShot(buf));
        FlakTurretPackets.Shot single = new FlakTurretPackets.Shot(42L, 1, 2, 3, 0, -1, 0f, 1f, 0f, 100L);
        FlakTurretPackets.write(buf, single);
        assertEquals(-1, FlakTurretPackets.readShot(buf).barrageIndex());
    }

    @Test
    void aBurstRoundTrips() {
        FlakTurretPackets.Burst burst = new FlakTurretPackets.Burst(5L, 1_000.25, 90.5, -4_000.75, 2, 1, 3);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        FlakTurretPackets.write(buf, burst);
        assertEquals(burst, FlakTurretPackets.readBurst(buf));
        assertTrue(FlakTurretBroadcast.BURST_RADIUS_METRES > FlakTurretBroadcast.SHOT_RADIUS_METRES,
                "a burst is seen farther than a shot");
    }

    @Test
    void aStatusRoundTripsAndIsBounded() {
        List<FlakTurretPackets.Turret> turrets = new ArrayList<>();
        for (int i = 0; i < FlakTurretPackets.MAX_TURRETS + 5; i++) {
            turrets.add(new FlakTurretPackets.Turret(i, 64, -i, 0f, 1f, 0f, i % 2 == 0, 300));
        }
        FlakTurretPackets.Status status = new FlakTurretPackets.Status(7L, turrets);
        assertEquals(FlakTurretPackets.MAX_TURRETS, status.turrets().size());
        assertEquals(255, status.turrets().get(0).charge(), "charge is a byte");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        FlakTurretPackets.write(buf, status);
        assertEquals(status, FlakTurretPackets.readStatus(buf));
    }

    @Test
    void anOversizedStatusIsRefused() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeLong(1L);
        buf.writeByte(FlakTurretPackets.MAX_TURRETS + 1);
        assertThrows(IllegalArgumentException.class, () -> FlakTurretPackets.readStatus(buf));
    }

    @Test
    void statusInterestIsCloserThanShotInterest() {
        assertTrue(FlakTurretBroadcast.STATUS_RADIUS_METRES < FlakTurretBroadcast.SHOT_RADIUS_METRES);
        assertTrue(FlakTurretBroadcast.within(128.0, 0, 0, 0, 127.9, 0, 0));
        assertFalse(FlakTurretBroadcast.within(128.0, 0, 0, 0, 128.1, 0, 0));
    }
}
