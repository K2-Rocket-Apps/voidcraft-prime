package dev.voidcraft.model.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.warp.Warp;
import java.util.Objects;
import java.util.Optional;

/**
 * A charted warp lane between two star systems (ADR-0169 D3). Lanes are undirected: a lane from Sol to Centauri is
 * also the way back. Two systems with no charted lane between them have no route between them, which is what
 * "disconnected" means on the Helm map.
 *
 * @param key the stable identity
 * @param from one system's key
 * @param to the other system's key
 * @param details the charted truth about the lane
 * @param publicLevel what every ship's charts know of it from the start
 * @param requiredDrive the one drive that flies it (ADR-0194: the lane to Andromeda needs Transwarp), empty for a
 *     lane any drive flies, as every lane was before; both ways, as the lane is undirected
 */
public record Lane(CelestialKey key, CelestialKey from, CelestialKey to, NavDetails details, ChartLevel publicLevel,
        Optional<Warp.Kind> requiredDrive) {

    public Lane {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(details, "details");
        Objects.requireNonNull(publicLevel, "publicLevel");
        Objects.requireNonNull(requiredDrive, "requiredDrive");
        if (requiredDrive.filter(kind -> kind == Warp.Kind.NORMAL).isPresent()) {
            throw new IllegalArgumentException("every drive flies a lane plain Warp flies; name none: " + key);
        }
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("lane key is not replicable: " + key);
        }
        if (from.equals(to)) {
            throw new IllegalArgumentException("a lane joins two different systems: " + key);
        }
        if (details.security().isPresent() || details.faction().isPresent()) {
            throw new IllegalArgumentException("a lane's security and faction are its systems': " + key);
        }
    }

    /**
     * A lane any drive flies.
     *
     * @param key the stable identity
     * @param from one system's key
     * @param to the other system's key
     * @param details the charted truth about the lane
     * @param publicLevel what every ship's charts know of it from the start
     */
    public Lane(CelestialKey key, CelestialKey from, CelestialKey to, NavDetails details, ChartLevel publicLevel) {
        this(key, from, to, details, publicLevel, Optional.empty());
    }

    /**
     * @param drives whether a ship flies a drive (her working core for it, or plain Warp)
     * @return whether she may fly this lane
     */
    public boolean flownBy(java.util.function.Predicate<Warp.Kind> drives) {
        return requiredDrive.map(drives::test).orElse(true);
    }

    /**
     * @param system one of the lane's systems
     * @return the other one
     * @throws IllegalArgumentException when {@code system} is neither end
     */
    public CelestialKey otherEnd(CelestialKey system) {
        if (system.equals(from)) {
            return to;
        }
        if (system.equals(to)) {
            return from;
        }
        throw new IllegalArgumentException(system + " is not an end of " + key);
    }
}
