package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.ModelPoint;
import io.netty.buffer.Unpooled;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

/** ADR-0079's one packet: a player's own gravity state, and nothing a contradiction can mean. */
class CrewGravityPacketTest {

    @Test
    void bothStatesRoundTrip() {
        for (CrewGravityPacket.Payload payload : new CrewGravityPacket.Payload[] {
                CrewGravityPacket.Payload.RELEASED, new CrewGravityPacket.Payload(true, -28_669_955L),
                new CrewGravityPacket.Payload(true, 12L,
                        Optional.of(new ModelPoint(-28_669_952.5, 129.05, 12_290_060.5)))}) {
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
        forged.writeBoolean(false);
        assertThrows(IllegalArgumentException.class, () -> CrewGravityPacket.read(forged));
    }

    @Test
    void onlyAHeldPlayerIsPlacedInAShipsFrame() {
        assertThrows(IllegalArgumentException.class, () -> new CrewGravityPacket.Payload(false, 0L,
                Optional.of(new ModelPoint(1, 2, 3))));
        FriendlyByteBuf forged = new FriendlyByteBuf(Unpooled.buffer());
        forged.writeBoolean(true);
        forged.writeLong(9L);
        forged.writeBoolean(true);
        forged.writeDouble(Double.NaN);
        forged.writeDouble(0);
        forged.writeDouble(0);
        assertThrows(IllegalArgumentException.class, () -> CrewGravityPacket.read(forged));
    }
}
