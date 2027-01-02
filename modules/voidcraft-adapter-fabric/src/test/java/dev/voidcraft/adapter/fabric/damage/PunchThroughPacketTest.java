package dev.voidcraft.adapter.fabric.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The punch-through channel's wire contract: its exact size, what round-trips, what is refused. */
class PunchThroughPacketTest {

    private static PunchThroughPacket.Payload sample() {
        return new PunchThroughPacket.Payload(42L, 10.25, 20.5, -3.75, 7.5, 8.5, 7.5, 0.625f, 4, 9_001L);
    }

    @Test
    @DisplayName("one payload costs exactly the documented size and round-trips every field")
    void roundTrips() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        PunchThroughPacket.write(buf, sample());
        assertEquals(PunchThroughPacket.ENCODED_BYTES, buf.readableBytes());
        assertEquals(69, PunchThroughPacket.ENCODED_BYTES);

        PunchThroughPacket.Payload read = PunchThroughPacket.read(buf);

        assertEquals(sample(), read);
        assertEquals(0, buf.readableBytes(), "the reader consumes exactly what was written");
    }

    @Test
    @DisplayName("a payload of another length is refused before anything is read")
    void refusesAnotherLength() {
        FriendlyByteBuf shorter = new FriendlyByteBuf(Unpooled.buffer());
        PunchThroughPacket.write(shorter, sample());
        shorter.writerIndex(shorter.writerIndex() - 1);
        FriendlyByteBuf longer = new FriendlyByteBuf(Unpooled.buffer());
        PunchThroughPacket.write(longer, sample());
        longer.writeByte(0);

        assertThrows(IllegalArgumentException.class, () -> PunchThroughPacket.read(shorter));
        assertThrows(IllegalArgumentException.class, () -> PunchThroughPacket.read(longer));
        assertEquals(PunchThroughPacket.ENCODED_BYTES + 1, longer.readableBytes(), "nothing was read");
    }

    @Test
    @DisplayName("a source id is one unsigned byte")
    void sourceIsOneByte() {
        assertThrows(IllegalArgumentException.class,
                () -> new PunchThroughPacket.Payload(1L, 0, 0, 0, 0, 0, 0, 0.5f, 256, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> new PunchThroughPacket.Payload(1L, 0, 0, 0, 0, 0, 0, 0.5f, -1, 1L));
    }
}
