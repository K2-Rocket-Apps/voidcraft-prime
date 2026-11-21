package dev.voidcraft.adapter.fabric.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.voidcraft.adapter.fabric.audio.ShipAmbience;
import dev.voidcraft.adapter.fabric.audio.ShipCuePacket;
import dev.voidcraft.model.audio.AmbientKind;
import io.netty.buffer.Unpooled;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipSoundWiringTest {

    @Test
    @DisplayName("a machine block's registered name says what it sounds like, whatever its class")
    void aMachineIsKnownByItsName() {
        assertEquals(Optional.of(AmbientKind.REACTOR), ShipAmbience.kindOfPath("reactor_core"));
        assertEquals(Optional.of(AmbientKind.REACTOR), ShipAmbience.kindOfPath("reactor_core_capital"));
        assertEquals(Optional.of(AmbientKind.MACHINERY), ShipAmbience.kindOfPath("life_support_unit_light"));
        assertEquals(Optional.of(AmbientKind.MACHINERY), ShipAmbience.kindOfPath("gravity_generator"));
        assertEquals(Optional.of(AmbientKind.MACHINERY), ShipAmbience.kindOfPath("power_generator"));
        assertEquals(Optional.of(AmbientKind.VENT), ShipAmbience.kindOfPath("atmosphere_vent"));
        assertEquals(Optional.of(AmbientKind.CONSOLE), ShipAmbience.kindOfPath("tactical_console"));
        assertEquals(Optional.of(AmbientKind.CONSOLE), ShipAmbience.kindOfPath("computer_station"));
        assertEquals(Optional.empty(), ShipAmbience.kindOfPath("hull_plate"));
        assertEquals(Optional.empty(), ShipAmbience.kindOfPath("console_kit"),
                "a kit is an item's block, not a console");
        assertEquals(Optional.empty(), ShipAmbience.kindOfPath("power_conduit"));
    }

    @Test
    @DisplayName("a ship cue survives the wire at its declared size, and an unknown kind is not guessed at")
    void aShipCueRoundTrips() {
        for (ShipCuePacket.Kind kind : ShipCuePacket.Kind.values()) {
            ShipCuePacket.Payload sent = new ShipCuePacket.Payload(kind.ordinal(), -28_000_123, 71, 14_000_456);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ShipCuePacket.write(buf, sent);
            assertEquals(ShipCuePacket.ENCODED_BYTES, buf.readableBytes());
            ShipCuePacket.Payload read = ShipCuePacket.read(buf);
            assertEquals(sent, read);
            assertEquals(kind, ShipCuePacket.kindOf(read));
        }
        assertNull(ShipCuePacket.kindOf(new ShipCuePacket.Payload(200, 0, 0, 0)));
    }
}
