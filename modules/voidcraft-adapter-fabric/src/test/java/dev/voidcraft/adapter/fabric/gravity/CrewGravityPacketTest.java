package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

/** ADR-0079's one packet: a player's own gravity state, and nothing a contradiction can mean. */
class CrewGravityPacketTest {

    @Test
    void bothStatesRoundTrip() {
        for (CrewGravityPacket.Payload payload : new CrewGravityPacket.Payload[] {
                CrewGravityPacket.Payload.RELEASED, new CrewGravityPacket.Payload(true, -28_669_955L)}) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            CrewGravityPacket.write(buf, payload);
            assertEquals(payload, CrewGravityPacket.read(buf));
            assertEquals(0, buf.readableBytes());
        }
    }

    @Test
    void aHeldStateNamesAShipAndAReleasedOneDoesNot() {
        assertThrows(IllegalArgumentException.class, () -> new CrewGravityPacket.Payload(true, 0L));
        assertThrows(IllegalArgumentException.class, () -> new CrewGravityPacket.Payload(false, 7L));
        FriendlyByteBuf forged = new FriendlyByteBuf(Unpooled.buffer());
        forged.writeBoolean(true);
        forged.writeLong(0L);
        assertThrows(IllegalArgumentException.class, () -> CrewGravityPacket.read(forged));
    }
}
