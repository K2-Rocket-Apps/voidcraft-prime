package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The {@code /voidcraftdev ship spawn|spawned|despawn} verbs, as the gateway reaches them.
 *
 * <p>An interface rather than the spawn service itself so this package does not depend on the
 * scenario package that depends on it; the composition root supplies the live one. Every refusal is
 * a {@link DevCommandException}.
 */
public interface DevShipSpawnControl {

    /** The control a server without the service has: every verb says so. */
    DevShipSpawnControl NONE = new DevShipSpawnControl() {
        @Override
        public List<String> kinds() {
            return List.of();
        }

        @Override
        public List<String> spawn(String kind, DimensionKey dimension, WorldPoint origin, float yawDegrees,
                Optional<UUID> player) {
            throw new DevCommandException("ships cannot be spawned on this server");
        }

        @Override
        public List<String> spawned() {
            return List.of("ships cannot be spawned on this server");
        }

        @Override
        public List<String> despawn(String which) {
            throw new DevCommandException("ships cannot be spawned on this server");
        }
    };

    /** @return the kinds {@link #spawn} builds, for tab completion */
    List<String> kinds();

    /**
     * Starts building a ship beside a point, on clear ground nobody built on, without touching a
     * running scenario or any ship it holds.
     *
     * @param kind one of {@link #kinds()}
     * @param dimension where
     * @param origin where the asker stands, or the point named from the console
     * @param yawDegrees which way the asker faces, which the first site tried lies toward
     * @param player who asked, told how the build goes; empty from the console
     * @return what was started
     * @throws DevCommandException when the kind is unknown or the server holds as many as it allows
     */
    List<String> spawn(String kind, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player);

    /**
     * Starts building a second ship from the blocks another ship holds now, beside her, as an ordinary spawn: it is
     * listed by {@link #spawned()} and taken away by {@link #despawn}. The source is only read.
     *
     * @param original the ship to copy
     * @param yawDegrees which way the asker faces, which the first site tried lies toward
     * @param player who asked, told how the build goes; empty from the console
     * @return what was started
     * @throws DevCommandException when the ship cannot be read now, one spawn is still being built, or the server holds
     *     as many spawned ships as it allows
     */
    default List<String> copy(ShipKey original, float yawDegrees, Optional<UUID> player) {
        throw new DevCommandException("ships cannot be copied on this server");
    }

    /** @return one line per ship this command spawned, built or building */
    List<String> spawned();

    /**
     * Takes away one spawned ship, or all of them, with its pad and everything its build held.
     *
     * @param which the number {@link #spawned()} lists, or {@code all}
     * @return what was taken away
     * @throws DevCommandException when there is no such spawned ship
     */
    List<String> despawn(String which);
}
