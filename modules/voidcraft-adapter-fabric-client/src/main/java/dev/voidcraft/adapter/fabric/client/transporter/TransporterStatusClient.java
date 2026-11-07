package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.model.transporter.TransporterShipStatus;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * What the server last told this seat of its ship's transporters (plan sections 12.3 and 13.5): the open windows, the
 * window requests waiting on Tactical, the policy, and each installation's load. Only a seat at Tactical, the Captain's
 * console or Engineering is sent it.
 */
public final class TransporterStatusClient {

    private static volatile Optional<TransporterShipStatus> status = Optional.empty();
    private static volatile long received;

    private TransporterStatusClient() {
    }

    /** Registers the receiver; once. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(TransporterNetworking.STATUS, (client, handler, buf, sender) -> {
            TransporterShipStatus decoded;
            try {
                decoded = TransporterShipStatus.decode(buf.readByteArray(4096));
            } catch (RuntimeException malformed) {
                return;
            }
            client.execute(() -> {
                status = Optional.of(decoded);
                received++;
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            status = Optional.empty();
            received++;
        }));
    }

    /** @return the last status, empty before the first */
    public static Optional<TransporterShipStatus> status() {
        return status;
    }

    /** @return how many statuses have arrived, so a screen can rebuild when it changes */
    public static long received() {
        return received;
    }
}
