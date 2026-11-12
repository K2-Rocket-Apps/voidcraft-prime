package dev.voidcraft.adapter.fabric.client.seat;

import dev.voidcraft.adapter.fabric.seat.SeatIds;
import dev.voidcraft.contract.seat.SeatCodec;
import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.contract.seat.SeatStatusProjection;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The seat channels' client ends (ADR-0130 D4, D5). */
public final class SeatNetworking {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/seat");
    private static final SeatCodec CODEC = new SeatCodec();

    private SeatNetworking() {
    }

    static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(SeatIds.SEAT_STATUS, (client, handler, buf, sender) -> {
            Optional<SeatStatusProjection> status;
            try {
                status = buf.readBoolean()
                        ? Optional.of(CODEC.decodeStatus(buf.readByteArray(SeatCodec.MAX_STATUS_BYTES)))
                        : Optional.empty();
            } catch (RuntimeException malformed) {
                LOG.warn("dropped a malformed seat status: {}", malformed.getMessage());
                return;
            }
            client.execute(() -> SeatClientState.accept(status));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            SeatClientState.accept(Optional.empty());
            FighterFlightInput.disconnect();
            SeatChaseView.reset();
        }));
    }

    /**
     * Sends one request; does nothing when the server does not speak the seat channel.
     *
     * @param command the request
     */
    public static void send(SeatCommand command) {
        if (!ClientPlayNetworking.canSend(SeatIds.SEAT_COMMAND)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(CODEC.encode(command));
        ClientPlayNetworking.send(SeatIds.SEAT_COMMAND, buf);
    }
}
