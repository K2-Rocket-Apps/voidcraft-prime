package dev.voidcraft.model.power;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * The key a topology job is judged stale against.
 *
 * <p>ADR-0002 forbids a global structure version: an edit on one ship must not invalidate another
 * ship's rebuild. The epoch catches split/unload/reload; the topology version catches a superseding
 * edit of the same incarnation.
 *
 * @param ship the ship whose graph was snapshotted
 * @param epoch the incarnation at snapshot time
 * @param topologyVersion the graph version at snapshot time
 */
public record PowerJobStalenessKey(ShipKey ship, ShipEpoch epoch, long topologyVersion) {

    public PowerJobStalenessKey {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(epoch, "epoch");
        if (topologyVersion <= 0L) {
            throw new IllegalArgumentException(
                    "topology version must be positive, got " + topologyVersion);
        }
    }

    /**
     * Whether a live key still matches this snapshot.
     *
     * @param live the ship's current key
     * @return true when ship, epoch, and topology version are identical
     */
    public boolean matches(PowerJobStalenessKey live) {
        return equals(live);
    }
}
