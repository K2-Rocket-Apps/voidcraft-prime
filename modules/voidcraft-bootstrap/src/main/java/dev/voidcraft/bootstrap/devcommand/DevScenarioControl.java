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
        public List<String> tractorFilms() {
            return List.of("no scenarios are available on this server");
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

    /**
     * Starts a scenario with the ship the player will command.
     *
     * @param id the scenario
     * @param dimension where
     * @param origin the asker's position
     * @param yaw the asker's facing
     * @param player the asker, if a player
     * @param size the number typed after the scenario's name, if any
     * @param ship the ship to command; empty for the scenario's default
     * @return the lines to show
     */
    default List<String> start(String id, DimensionKey dimension, WorldPoint origin, float yaw,
            Optional<UUID> player, OptionalInt size, Optional<String> ship) {
        if (ship.isPresent()) {
            throw new DevCommandException(id + " has no ship to choose");
        }
        return start(id, dimension, origin, yaw, player, size);
    }

    /**
     * @param id the scenario
     * @return the ships it offers to command, the default first; empty when none or unknown
     */
    default List<dev.voidcraft.application.devcommand.ScenarioShipOption> ships(String id) {
        return List.of();
    }

    /**
     * Starts a scenario with the ship cast in each of its roles (ADR-0138).
     *
     * @param id the scenario
     * @param dimension where
     * @param origin the asker's position
     * @param yaw the asker's facing
     * @param player the asker, if a player
     * @param size the number typed after the scenario's name, if any
     * @param ship the ship to command; empty for the scenario's default
     * @param cast the ship named for each role, by role id; empty for every default
     * @return the lines to show
     */
    default List<String> start(String id, DimensionKey dimension, WorldPoint origin, float yaw,
            Optional<UUID> player, OptionalInt size, Optional<String> ship, java.util.Map<String, String> cast) {
        if (!cast.isEmpty()) {
            throw new DevCommandException(id + " has no cast to choose");
        }
        return start(id, dimension, origin, yaw, player, size, ship);
    }

    /**
     * @param id the scenario
     * @return why a start would be refused now, asked before a picker opens; empty when it may go ahead
     */
    default Optional<String> startRefusal(String id) {
        return Optional.empty();
    }

    /**
     * @param id the scenario
     * @return the roles it casts, each with its ships, the default first; empty when none or unknown
     */
    default List<dev.voidcraft.application.devcommand.ScenarioRoleOption> roles(String id) {
        return List.of();
    }

    /** Developer-only access to a numbered comparison ship, preserving normal chair admission. */
    default List<String> board(String id, UUID player, int number) {
        throw new DevCommandException("scenario boarding is unavailable");
    }

    /** @return one line per scenario */
    List<String> list();

    /** @return every scenario's name */
    List<String> names();

    /** @return the tractor films' lines to type, for {@code scenario tractor} alone */
    List<String> tractorFilms();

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
