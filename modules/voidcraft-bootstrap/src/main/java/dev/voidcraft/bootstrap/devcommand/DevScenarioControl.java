package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * The {@code /voidcraftdev scenario} verbs, as the gateway reaches them.
 *
 * <p>An interface rather than the scenario manager itself so this package does not depend on the
 * scenario package that depends on it; the composition root supplies the live one. Every refusal is
 * a {@link DevCommandException}.
 */
public interface DevScenarioControl {

    /** The control a server without scenarios has: every verb says so. */
    DevScenarioControl NONE = new DevScenarioControl() {
        @Override
        public List<String> list() {
            return List.of("no scenarios are available on this server");
        }

        @Override
        public List<String> names() {
            return List.of();
        }

        @Override
        public List<String> start(String id, DimensionKey dimension, WorldPoint origin, float yaw,
                Optional<UUID> player, OptionalInt size) {
            throw new DevCommandException("no scenarios are available on this server");
        }

        @Override
        public List<String> stop() {
            return List.of("no scenario is running");
        }

        @Override
        public List<String> status() {
            return List.of("no scenario is running");
        }
    };

    /** @return one line per scenario */
    List<String> list();

    /** @return every scenario's name */
    List<String> names();

    /**
     * @param id the scenario
     * @param dimension where
     * @param origin the asker's position
     * @param yaw the asker's facing
     * @param player the asker, if a player
     * @param size the number typed after the scenario's name, if any
     * @return lines to show
     */
    List<String> start(String id, DimensionKey dimension, WorldPoint origin, float yaw, Optional<UUID> player,
            OptionalInt size);

    /** @return lines to show */
    List<String> stop();

    /** @return lines to show */
    List<String> status();

    /**
     * @param id the staged scenario to start
     * @return lines to show
     */
    default List<String> startStaged(String id) {
        throw new DevCommandException("no scenarios are available on this server");
    }

    /**
     * @param id the scenario named
     * @return lines to show
     */
    default List<String> status(String id) {
        return status();
    }

    /**
     * @param id the scenario named
     * @return lines to show
     */
    default List<String> stop(String id) {
        return stop();
    }
}
