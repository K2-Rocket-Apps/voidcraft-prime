package dev.voidcraft.adapter.fabric.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class PowerPanelCodecTest {
    private static final ShipKey SHIP = new ShipKey(9_000_000_123L);

    private static PowerPanelReport report(int breakers, String label) {
        List<PowerPanelReport.Breaker> rows = new ArrayList<>();
        BreakerMover[] movers = BreakerMover.values();
        for (int i = 1; i <= breakers; i++) {
            rows.add(new PowerPanelReport.Breaker(i, new BlockCell(-30_000 + i, -64, 29_999_999), label,
                    i % 2 == 0, i % 3 == 0, i % 5 == 0, i % 7 == 0, movers[i % movers.length]));
        }
        return new PowerPanelReport(SHIP, EmergencyPowerMode.COMBAT, rows, 9, 4_096L * 100 * 4 * 6,
                4_096L * 100 * 4 * 8, 4_096L * 20 * 4 * 8, 1_234, 56_789,
                new PowerPanelReport.Lock(true, true, false, 312, 2, PowerPanelReport.LockCause.NO_GENERATION));
    }

    private static FriendlyByteBuf buf() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    @Test
    void aReportComesBackAsItWasSent() {
        PowerPanelReport sent = report(5, "Main engineering");
        FriendlyByteBuf buf = buf();
        PowerPanelCodec.write(buf, 17, sent);
        var read = PowerPanelCodec.read(buf).orElseThrow();
        assertEquals(17, read.menu());
        assertEquals(sent, read.report());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    void anOffLockAndNoBreakersComeBack() {
        PowerPanelReport sent = new PowerPanelReport(SHIP, EmergencyPowerMode.OFF, List.of(), 0, 0, 0, 0, 0, 0,
                PowerPanelReport.Lock.OFF);
        FriendlyByteBuf buf = buf();
        PowerPanelCodec.write(buf, 0, sent);
        assertEquals(sent, PowerPanelCodec.read(buf).orElseThrow().report());
    }

    @Test
    void thirtyTwoBreakersWithLongLabelsFitTheLimit() {
        String label = "\u00c9".repeat(16);
        assertEquals(32, label.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        FriendlyByteBuf buf = buf();
        PowerPanelCodec.write(buf, Integer.MAX_VALUE, report(32, label));
        assertTrue(buf.readableBytes() <= PowerPanelCodec.MAX_BYTES, "wrote " + buf.readableBytes());
        assertEquals(32, PowerPanelCodec.read(buf).orElseThrow().report().breakers().size());
    }

    @Test
    void aThirtyThirdBreakerIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> report(33, ""));
        FriendlyByteBuf buf = buf();
        PowerPanelCodec.write(buf, 1, report(32, ""));
        // version 1 byte, menu 1 (one varint byte), ship 8, autoMode 1: the count is byte 11.
        assertEquals(32, buf.getUnsignedByte(11));
        buf.setByte(11, 33);
        assertEquals(Optional.empty(), PowerPanelCodec.read(buf));
    }

    @Test
    void aShortOrLongOrWrongVersionPacketIsRefused() {
        FriendlyByteBuf whole = buf();
        PowerPanelCodec.write(whole, 3, report(4, "Bridge"));
        byte[] bytes = new byte[whole.readableBytes()];
        whole.getBytes(0, bytes);
        for (int cut = 0; cut < bytes.length; cut++) {
            FriendlyByteBuf shortened = buf();
            shortened.writeBytes(bytes, 0, cut);
            assertEquals(Optional.empty(), PowerPanelCodec.read(shortened), "cut at " + cut);
        }
        FriendlyByteBuf longer = buf();
        longer.writeBytes(bytes).writeByte(0);
        assertEquals(Optional.empty(), PowerPanelCodec.read(longer));
        FriendlyByteBuf version = buf();
        version.writeBytes(bytes);
        version.setByte(0, 1);
        assertEquals(Optional.empty(), PowerPanelCodec.read(version));
        FriendlyByteBuf huge = buf();
        huge.writeZero(PowerPanelCodec.MAX_BYTES + 1);
        assertEquals(Optional.empty(), PowerPanelCodec.read(huge));
    }

    /** The reserve kept for life support is part of what the batteries hold, and an untimed lock comes back. */
    @Test
    void theReserveAndAnUntimedClockComeBack() {
        assertThrows(IllegalArgumentException.class, () -> new PowerPanelReport(SHIP, EmergencyPowerMode.OFF,
                List.of(), 0, 10, 100, 101, 0, 0, PowerPanelReport.Lock.OFF));
        PowerPanelReport sent = new PowerPanelReport(SHIP, EmergencyPowerMode.AUTO, List.of(), 0, 32_768, 163_840,
                32_768, 0, 0, new PowerPanelReport.Lock(true, false, true, PowerPanelReport.Lock.UNTIMED, 1,
                        PowerPanelReport.LockCause.NO_GENERATION));
        FriendlyByteBuf buf = buf();
        PowerPanelCodec.write(buf, 5, sent);
        assertEquals(sent, PowerPanelCodec.read(buf).orElseThrow().report());
        assertEquals(2, PowerPanelCodec.VERSION);
    }

    @Test
    void anUnknownMoverOrCauseIsRefused() {
        FriendlyByteBuf buf = buf();
        PowerPanelCodec.write(buf, 3, report(0, ""));
        // The last byte is the lock cause.
        buf.setByte(buf.writerIndex() - 1, PowerPanelReport.LockCause.values().length);
        assertEquals(Optional.empty(), PowerPanelCodec.read(buf));
    }

    @Test
    void anOrderIsExactlyTwentySevenBytes() {
        var order = new PowerPanelOrder(42, SHIP.value(), PowerPanelOrder.Action.SET_BREAKER, 32,
                new BlockCell(-30_000_000, -64, 29_999_999), true);
        FriendlyByteBuf buf = buf();
        order.write(buf);
        assertEquals(PowerPanelOrder.BYTES, buf.readableBytes());
        assertEquals(27, PowerPanelOrder.BYTES);
        assertEquals(Optional.of(order), PowerPanelOrder.read(buf));
        var lockOff = new PowerPanelOrder(42, SHIP.value(), PowerPanelOrder.Action.LOCK_OFF, 0,
                PowerPanelOrder.NO_CELL, false);
        FriendlyByteBuf off = buf();
        lockOff.write(off);
        assertEquals(Optional.of(lockOff), PowerPanelOrder.read(off));
    }

    @Test
    void aMalformedOrderIsRefused() {
        FriendlyByteBuf longer = order(42, 0, 1, 1);
        longer.writeByte(0);
        assertEquals(Optional.empty(), PowerPanelOrder.read(longer), "a byte too many");
        FriendlyByteBuf version1 = buf();
        version1.writeInt(42).writeLong(SHIP.value()).writeByte(0).writeByte(1).writeByte(1);
        assertEquals(Optional.empty(), PowerPanelOrder.read(version1), "version 1's fifteen bytes");
        FriendlyByteBuf lockWithCell = buf();
        lockWithCell.writeInt(42).writeLong(SHIP.value()).writeByte(1).writeByte(0).writeInt(1).writeInt(2).writeInt(3)
                .writeByte(0);
        assertEquals(Optional.empty(), PowerPanelOrder.read(lockWithCell), "the lock order names no cell");
        assertEquals(Optional.empty(), PowerPanelOrder.read(order(42, 2, 1, 1)), "unknown action");
        assertEquals(Optional.empty(), PowerPanelOrder.read(order(42, 0, 1, 2)), "closed is 0 or 1");
        assertEquals(Optional.empty(), PowerPanelOrder.read(order(42, 0, 0, 1)), "breakers start at 1");
        assertEquals(Optional.empty(), PowerPanelOrder.read(order(42, 0, 33, 1)), "at most 32 listed");
        assertEquals(Optional.empty(), PowerPanelOrder.read(order(42, 1, 3, 0)), "the lock order names no breaker");
        assertEquals(Optional.empty(), PowerPanelOrder.read(order(-1, 0, 1, 1)), "no menu has a negative id");
    }

    private static FriendlyByteBuf order(int menu, int action, int number, int closed) {
        FriendlyByteBuf buf = buf();
        buf.writeInt(menu).writeLong(SHIP.value()).writeByte(action).writeByte(number);
        buf.writeInt(action == 1 ? 0 : 4).writeInt(action == 1 ? 0 : 5).writeInt(action == 1 ? 0 : 6).writeByte(closed);
        return buf;
    }
}
