package dev.voidcraft.adapter.fabric.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code voidcraft:economy_prices}: the server's sell prices, for tooltips only; a client never sends one back. */
class EconomyPricePacketTest {

    @Test
    @DisplayName("the table round-trips, and only priced items are sent")
    void roundTrip() {
        Map<String, Long> prices = new LinkedHashMap<>();
        prices.put("minecraft:diamond", 588_235L);
        prices.put("minecraft:bedrock", 0L);
        prices.put("minecraft:oak_planks", 1_271L);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        EconomyPricePacket.write(buf, prices, 250);
        EconomyPricePacket.Prices read = EconomyPricePacket.read(buf);
        assertEquals(Map.of("minecraft:diamond", 588_235L, "minecraft:oak_planks", 1_271L), read.units());
        assertEquals(250, read.overPermille());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    @DisplayName("a packet claiming more entries than the cap is refused before anything is read")
    void capped() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(EconomyPricePacket.VERSION);
        buf.writeVarInt(200);
        buf.writeVarInt(EconomyPricePacket.MAX_ENTRIES + 1);
        assertThrows(IllegalArgumentException.class, () -> EconomyPricePacket.read(buf));
    }
}
