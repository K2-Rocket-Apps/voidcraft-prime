package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Client-thread store of the bridge readout this client's own seat has been sent.
 *
 * <p>It rejects a duplicate or stale authoritative version for the same rendered ship, exactly as
 * {@code DecompressionClientState} does, and it computes nothing: every field it holds was decided
 * by a server-side projector and scoped there. A screen that draws from this store is drawing what
 * the server said, which is the whole point of the channel existing.
 */
public final class BridgeReadoutClientState {

    private static final Map<Long, BridgeReadoutProjection> SHIPS = new LinkedHashMap<>();

    private BridgeReadoutClientState() {
    }

    /**
     * Applies only a version newer than this client's retained readout for the same ship.
     *
     * @param shipId the rendered ship id
     * @param readout the arriving readout
     * @return whether it was applied
     */
    public static boolean accept(long shipId, BridgeReadoutProjection readout) {
        Objects.requireNonNull(readout, "readout");
        BridgeReadoutProjection current = SHIPS.get(shipId);
        if (current != null && readout.stateVersion() <= current.stateVersion()) {
            return false;
        }
        SHIPS.put(shipId, readout);
        return true;
    }

    /**
     * Forgets one ship's readout, on an entitlement removal.
     *
     * @param shipId the rendered ship id
     */
    public static void clear(long shipId) {
        SHIPS.remove(shipId);
    }

    /**
     * What this client currently holds for one ship.
     *
     * @param shipId the rendered ship id
     * @return the readout, empty when none has been accepted
     */
    public static Optional<BridgeReadoutProjection> readout(long shipId) {
        return Optional.ofNullable(SHIPS.get(shipId));
    }

    /** Forgets every ship, on connect and on disconnect. */
    public static void reset() {
        SHIPS.clear();
    }
}
