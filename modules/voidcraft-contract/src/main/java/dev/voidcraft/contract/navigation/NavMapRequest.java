package dev.voidcraft.contract.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;
import java.util.Optional;

/**
 * What a seated Helm asks its map for (ADR-0169 D7): which level to look at, what is selected, and which page of
 * that level's children. It names destinations by key only; the server resolves each against the ship's own
 * charts, and a key the ship has not charted is answered as if it had not been asked.
 *
 * @param focus the destination whose children to show; empty for wherever the ship is
 * @param selection the destination to describe and route to; empty for none
 * @param page which page of children, from zero
 */
public record NavMapRequest(Optional<CelestialKey> focus, Optional<CelestialKey> selection, int page) {

    /**
     * ADR-0194: the level above the galaxies, which no chart names: a request focused on it is answered with every
     * galaxy the ship has charted and the charted lanes between them, once she has charted two; with one it is
     * answered as if it had not been asked.
     */
    public static final CelestialKey KNOWN_SPACE = new CelestialKey("voidcraft", "known_space");

    /** The highest page a request may ask for. */
    public static final int MAX_PAGE = 1_024;

    public NavMapRequest {
        Objects.requireNonNull(focus, "focus");
        Objects.requireNonNull(selection, "selection");
        if (page < 0 || page > MAX_PAGE) {
            throw new IllegalArgumentException("page must be in [0, " + MAX_PAGE + "], got " + page);
        }
        focus.ifPresent(NavMapRequest::requireReplicable);
        selection.ifPresent(NavMapRequest::requireReplicable);
    }

    private static void requireReplicable(CelestialKey key) {
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("not a replicable key");
        }
    }

    /** @return the level above the galaxies, nothing selected (ADR-0194) */
    public static NavMapRequest knownSpace() {
        return new NavMapRequest(Optional.of(KNOWN_SPACE), Optional.empty(), 0);
    }

    /** @return the map where the ship is, nothing selected */
    public static NavMapRequest here() {
        return new NavMapRequest(Optional.empty(), Optional.empty(), 0);
    }
}
