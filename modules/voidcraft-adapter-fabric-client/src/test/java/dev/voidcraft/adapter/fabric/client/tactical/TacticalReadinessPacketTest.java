package dev.voidcraft.adapter.fabric.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.tactical.TacticalReadinessPacket;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.MalformedTacticalReadinessException;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessCodec;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162's channel: the widest report the contract can hold crosses the wire unchanged and
 * inside the packet's own byte budget, a removal crosses as a removal, and a payload that is too
 * long or is not a report is refused rather than trusted.
 */
class TacticalReadinessPacketTest {

    private static final long SHIP_ID = 884_211L;

    @Test
    @DisplayName("a full complement round-trips unchanged inside the declared byte budget")
    void fullComplementRoundTrips() {
        TacticalReadinessPacket.Payload sent = TacticalReadinessPacket.Payload.report(SHIP_ID, fullComplement());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        TacticalReadinessPacket.write(buf, sent);
        int encodedBytes = buf.readableBytes();
        TacticalReadinessPacket.Payload received = TacticalReadinessPacket.read(buf);

        assertEquals(sent, received);
        assertEquals(0, buf.readableBytes(), "the reader must consume exactly what the writer wrote");
        int reportBytes = new TacticalReadinessCodec().encode(fullComplement()).length;
        assertTrue(reportBytes <= TacticalReadinessPacket.MAX_ENCODED_BYTES,
                "a full complement is " + reportBytes + " bytes, over the "
                        + TacticalReadinessPacket.MAX_ENCODED_BYTES + "-byte budget");
        assertTrue(encodedBytes > reportBytes, "the ship id and present flag frame the report");
    }

    @Test
    @DisplayName("an unarmed report round-trips as a report, not as a removal")
    void unarmedReportRoundTrips() {
        TacticalReadinessPacket.Payload sent =
                TacticalReadinessPacket.Payload.report(SHIP_ID, TacticalReadinessProjection.unarmed());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        TacticalReadinessPacket.write(buf, sent);
        TacticalReadinessPacket.Payload received = TacticalReadinessPacket.read(buf);

        assertEquals(sent, received);
        assertTrue(received.report().isPresent());
    }

    @Test
    @DisplayName("an entitlement removal round-trips with no report at all")
    void clearRoundTrips() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        TacticalReadinessPacket.write(buf, TacticalReadinessPacket.Payload.clear(SHIP_ID));

        assertEquals(Long.BYTES + 1, buf.readableBytes(), "a removal carries only the ship and the flag");
        TacticalReadinessPacket.Payload received = TacticalReadinessPacket.read(buf);
        assertEquals(TacticalReadinessPacket.Payload.clear(SHIP_ID), received);
        assertEquals(Optional.empty(), received.report());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    @DisplayName("a length prefix over the byte budget is refused before anything is allocated")
    void oversizedByteArrayIsRejected() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeLong(SHIP_ID);
        buf.writeBoolean(true);
        buf.writeByteArray(new byte[TacticalReadinessPacket.MAX_ENCODED_BYTES + 1]);

        assertThrows(DecoderException.class, () -> TacticalReadinessPacket.read(buf));
    }

    @Test
    @DisplayName("bytes inside the budget that are not a report are refused as malformed")
    void malformedByteArrayIsRejected() {
        byte[] valid = new TacticalReadinessCodec().encode(fullComplement());

        assertThrows(MalformedTacticalReadinessException.class,
                () -> TacticalReadinessPacket.read(framed(new byte[] {1, 2, 3})));
        assertThrows(MalformedTacticalReadinessException.class,
                () -> TacticalReadinessPacket.read(framed(Arrays.copyOf(valid, valid.length - 1))),
                "a truncated report");
        assertThrows(MalformedTacticalReadinessException.class,
                () -> TacticalReadinessPacket.read(framed(Arrays.copyOf(valid, valid.length + 1))),
                "a report with trailing bytes");
        byte[] wrongVersion = valid.clone();
        wrongVersion[3] = (byte) (TacticalReadinessCodec.VERSION + 1);
        assertThrows(MalformedTacticalReadinessException.class,
                () -> TacticalReadinessPacket.read(framed(wrongVersion)), "an unknown format version");
        byte[] tooManyWeapons = unarmedBytes();
        tooManyWeapons[Integer.BYTES] = (byte) (TacticalReadinessProjection.MAXIMUM_WEAPONS + 1);
        assertThrows(MalformedTacticalReadinessException.class,
                () -> TacticalReadinessPacket.read(framed(tooManyWeapons)), "a row count over the ceiling");
    }

    private static byte[] unarmedBytes() {
        return new TacticalReadinessCodec().encode(TacticalReadinessProjection.unarmed());
    }

    private static FriendlyByteBuf framed(byte[] report) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeLong(SHIP_ID);
        buf.writeBoolean(true);
        buf.writeByteArray(report);
        return buf;
    }

    /** Every list at its ceiling and omitting more, every launcher row with a magazine or its fault. */
    private static TacticalReadinessProjection fullComplement() {
        List<WeaponMountReadiness> weapons = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_WEAPONS; slot++) {
            weapons.add(slot % 2 == 0
                    ? new WeaponMountReadiness(slot, WeaponKind.SPINAL,
                            Optional.of(WeaponFaultCode.INSUFFICIENT_CHARGE), 350, 1000,
                            PowerFeed.SHORT, ThermalAlarmLevel.WARNING, 650, 3)
                    : new WeaponMountReadiness(slot, WeaponKind.BEAM, Optional.empty(), 1000, 250,
                            PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, 0, 0));
        }
        List<LauncherReadiness> launchers = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_LAUNCHERS; slot++) {
            launchers.add(slot % 2 == 0
                    ? new LauncherReadiness(slot, MunitionKind.MISSILE,
                            Optional.of(LauncherFaultCode.LAUNCHER_UNKNOWN), PowerFeed.UNFED,
                            ThermalAlarmLevel.NOMINAL, 0, 0, Optional.empty())
                    : new LauncherReadiness(slot, MunitionKind.TORPEDO,
                            Optional.of(LauncherFaultCode.OVERHEATED), PowerFeed.FED,
                            ThermalAlarmLevel.CRITICAL, TacticalReadinessProjection.MAXIMUM_HEAT_PERMILLE,
                            TacticalReadinessProjection.MAXIMUM_SECONDS,
                            Optional.of(new MagazineReadiness(MunitionKind.TORPEDO,
                                    MagazineReadiness.MAXIMUM_CAPACITY, MagazineReadiness.MAXIMUM_CAPACITY,
                                    TacticalReadinessProjection.MAXIMUM_SECONDS, true))));
        }
        List<PointDefenseMountReadiness> pointDefense = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_POINT_DEFENSE; slot++) {
            pointDefense.add(new PointDefenseMountReadiness(slot,
                    PointDefenseMode.values()[slot % PointDefenseMode.values().length], slot % 3 != 0,
                    slot % 2 == 0, PowerFeed.values()[slot % PowerFeed.values().length],
                    ThermalAlarmLevel.values()[slot % ThermalAlarmLevel.values().length], 150));
        }
        return new TacticalReadinessProjection(
                weapons, TacticalReadinessProjection.MAXIMUM_OMITTED,
                launchers, 2,
                pointDefense, 7);
    }
}
