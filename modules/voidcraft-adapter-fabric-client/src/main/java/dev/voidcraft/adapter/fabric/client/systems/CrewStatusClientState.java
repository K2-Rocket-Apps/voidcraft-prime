package dev.voidcraft.adapter.fabric.client.systems;

import dev.voidcraft.adapter.fabric.systems.CrewStatusPacket;
import dev.voidcraft.contract.systems.CrewStatusProjection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * The crew status this client was sent for the ships it stands beside an occupied chair of (ADR-0127 Amendment 3),
 * per rendered ship. It derives nothing: a chair's own-ship glass reads it, and reads NO FEED where it holds nothing.
 * A malformed payload is dropped, and the store is emptied at both connection boundaries.
 */
public final class CrewStatusClientState {

    private static final Map<Long, CrewStatusProjection> SHIPS = new LinkedHashMap<>();

    private CrewStatusClientState() {
    }

    /**
     * @param shipId the rendered ship id
     * @return the crew status this client holds for that ship, empty when none
     */
    public static Optional<CrewStatusProjection> status(long shipId) {
        return Optional.ofNullable(SHIPS.get(shipId));
    }

    /** Registers the receiver and the connection-boundary resets. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(CrewStatusPacket.CHANNEL, (client, handler, buf, sender) -> {
            CrewStatusPacket.Payload payload;
            try {
                payload = CrewStatusPacket.read(buf);
            } catch (RuntimeException malformed) {
                return;
            }
            client.execute(() -> payload.status().ifPresentOrElse(
                    status -> SHIPS.put(payload.shipId(), status), () -> SHIPS.remove(payload.shipId())));
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(SHIPS::clear));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(SHIPS::clear));
    }
}
