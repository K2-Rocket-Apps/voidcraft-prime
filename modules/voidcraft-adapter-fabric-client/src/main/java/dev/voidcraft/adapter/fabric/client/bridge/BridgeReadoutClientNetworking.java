package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeReadoutPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * Receives this client's own role-scoped bridge readout; it derives no alert, reading, or roster.
 *
 * <p>The store is cleared on both connect and disconnect for the reason the decompression receiver
 * states: the coordinator restarts a reconnected observer's transport version at one, so a client
 * that kept its old retained version would reject its own resynchronisation as stale.
 */
public final class BridgeReadoutClientNetworking {

    private BridgeReadoutClientNetworking() {
    }

    /** Registers the receiver and the connection-boundary resets. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                BridgeReadoutPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    BridgeReadoutPacket.Payload payload;
                    try {
                        payload = BridgeReadoutPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> payload.readout().ifPresentOrElse(
                            readout -> BridgeReadoutClientState.accept(payload.shipId(), readout),
                            () -> BridgeReadoutClientState.clear(payload.shipId())));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(BridgeReadoutClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(BridgeReadoutClientState::reset));
    }
}
