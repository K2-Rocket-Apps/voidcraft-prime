package dev.voidcraft.adapter.fabric.client.atmosphere;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Client-thread store that rejects duplicate or stale authoritative decompression versions. */
public final class DecompressionClientState {

    private static final Map<Long, DecompressionShipProjection> SHIPS = new LinkedHashMap<>();

    private DecompressionClientState() {
    }

    /** Apply only a version newer than this client's retained state for the same rendered ship. */
    public static boolean accept(long shipId, DecompressionShipProjection projection) {
        Objects.requireNonNull(projection, "projection");
        DecompressionShipProjection current = SHIPS.get(shipId);
        if (current != null && projection.stateVersion() <= current.stateVersion()) {
            return false;
        }
        SHIPS.put(shipId, projection);
        return true;
    }

    public static void clear(long shipId) {
        SHIPS.remove(shipId);
    }

    public static Optional<DecompressionShipProjection> state(long shipId) {
        return Optional.ofNullable(SHIPS.get(shipId));
    }

    public static void reset() {
        SHIPS.clear();
    }
}
