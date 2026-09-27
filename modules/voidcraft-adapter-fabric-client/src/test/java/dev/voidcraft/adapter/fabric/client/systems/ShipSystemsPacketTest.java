package dev.voidcraft.adapter.fabric.client.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.systems.ShipSystemsPacket;
import dev.voidcraft.contract.systems.MalformedShipSystemsException;
import dev.voidcraft.contract.systems.ShipSystemsCodec;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsPowerFeed;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0061's channel: a projection crosses the wire unchanged inside the packet's own byte budget, a
 * removal crosses as a removal, and a payload that is not a projection is refused rather than
 * trusted; and the client store keeps what it was sent and forgets it when told to.
 */
class ShipSystemsPacketTest {

    private static final long SHIP_ID = 771_203L;

    @Test
    @DisplayName("a fitted hull round-trips unchanged and framed by the ship id and present flag")
    void projectionRoundTrips() {
        ShipSystemsPacket.Payload sent = ShipSystemsPacket.Payload.projection(SHIP_ID, fitted());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        ShipSystemsPacket.write(buf, sent);
        int encodedBytes = buf.readableBytes();
        ShipSystemsPacket.Payload received = ShipSystemsPacket.read(buf);

        assertEquals(sent, received);
        assertEquals(0, buf.readableBytes(), "the reader must consume exactly what the writer wrote");
        assertTrue(encodedBytes > new ShipSystemsCodec().encode(fitted()).length);
    }

    @Test
    @DisplayName("the channel's budget is half ADR-0003's smallest per-observer tick ceiling")
    void budgetIsHalfTheTickCeiling() {
        assertEquals(8 * 1024, ShipSystemsPacket.MAX_ENCODED_BYTES);
    }

    @Test
    @DisplayName("an empty hull round-trips as a projection, and a removal as a removal")
    void emptyAndClearRoundTrip() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShipSystemsPacket.write(buf, ShipSystemsPacket.Payload.projection(SHIP_ID, ShipSystemsProjection.empty()));
        assertTrue(ShipSystemsPacket.read(buf).projection().isPresent());

        ShipSystemsPacket.write(buf, ShipSystemsPacket.Payload.clear(SHIP_ID));
        ShipSystemsPacket.Payload cleared = ShipSystemsPacket.read(buf);
        assertEquals(SHIP_ID, cleared.shipId());
        assertTrue(cleared.projection().isEmpty());
    }

    @Test
    @DisplayName("trailing bytes after a removal or a projection are refused")
    void trailingBytesRefused() {
        FriendlyByteBuf clear = new FriendlyByteBuf(Unpooled.buffer());
        ShipSystemsPacket.write(clear, ShipSystemsPacket.Payload.clear(SHIP_ID));
        clear.writeByte(0);
        assertThrows(IllegalArgumentException.class, () -> ShipSystemsPacket.read(clear));

        FriendlyByteBuf full = new FriendlyByteBuf(Unpooled.buffer());
        ShipSystemsPacket.write(full, ShipSystemsPacket.Payload.projection(SHIP_ID, fitted()));
        full.writeByte(0);
        assertThrows(IllegalArgumentException.class, () -> ShipSystemsPacket.read(full));
    }

    @Test
    @DisplayName("bytes that are not a projection are refused by the codec, not applied")
    void garbageRefused() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeLong(SHIP_ID);
        buf.writeBoolean(true);
        buf.writeByteArray(new byte[] {9, 9, 9});
        assertThrows(MalformedShipSystemsException.class, () -> ShipSystemsPacket.read(buf));
    }

    @Test
    @DisplayName("the client store holds the newest projection with the one it replaced, and forgets on clear")
    void clientStoreKeepsNewestAndForgets() {
        ShipSystemsClientState.reset();
        ShipSystemsClientState.accept(SHIP_ID, ShipSystemsProjection.empty());
        ShipSystemsClientState.accept(SHIP_ID, fitted());
        ShipSystemsClientState.Received received = ShipSystemsClientState.received(SHIP_ID).orElseThrow();
        assertEquals(fitted(), received.projection());
        assertEquals(Optional.of(ShipSystemsProjection.empty()), received.previous());
        ShipSystemsClientState.clear(SHIP_ID);
        assertTrue(ShipSystemsClientState.projection(SHIP_ID).isEmpty());
        ShipSystemsClientState.accept(SHIP_ID, fitted());
        ShipSystemsClientState.reset();
        assertTrue(ShipSystemsClientState.projection(SHIP_ID).isEmpty(), "a connection boundary forgets every ship");
    }

    private static ShipSystemsProjection fitted() {
        List<SystemsShieldFace> faces = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            faces.add(new SystemsShieldFace(region, 820, 1_000, true, false, 1));
        }
        BlockCell yard = new BlockCell(28_001_000, 64, -28_001_000);
        return new ShipSystemsProjection(
                List.of("voidcraft:weapon/beam_mount"),
                List.of(new SystemsComponentRow(0, yard, 700, ComponentOperatingState.DEGRADED,
                        Optional.of(new SystemsPowerFeed(90_000, 1_000, PowerShedReason.NONE)))),
                0, faces, new SystemsPowerSummary(true, 1, 0, 900_000, 400_000, 300_000, 300_000, 0, 0),
                List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0);
    }
}
