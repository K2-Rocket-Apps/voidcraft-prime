package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Who asked for a scenario, and from where.
 *
 * @param dimension the dimension to stage it in
 * @param origin where the asker stands, or the position the console named
 * @param yawDegrees which way they face, in Minecraft's convention; the arena is tried there first
 * @param player the player who asked, who becomes the observer; empty from the console
 * @param size the number typed after the scenario's name ({@link ScenarioDefinition#size}), if any
 */
public record ScenarioStartRequest(
        DimensionKey dimension, WorldPoint origin, float yawDegrees, Optional<UUID> player, OptionalInt size,
        Optional<String> ship) {

    public ScenarioStartRequest {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(ship, "ship");
    }

    /**
     * A request that names no ship: the scenario's default, when it has any.
     *
     * @param dimension the dimension to stage it in
     * @param origin where the asker stands
     * @param yawDegrees which way they face
     * @param player the player who asked
     * @param size the number typed after the name
     */
    public ScenarioStartRequest(DimensionKey dimension, WorldPoint origin, float yawDegrees, Optional<UUID> player,
            OptionalInt size) {
        this(dimension, origin, yawDegrees, player, size, Optional.empty());
    }

    /**
     * This request with the ship it will command settled.
     *
     * @param chosen the ship's id
     * @return the request
     */
    public ScenarioStartRequest withShip(String chosen) {
        return new ScenarioStartRequest(dimension, origin, yawDegrees, player, size, Optional.of(chosen));
    }

    /**
     * A request with no number after the name.
     *
     * @param dimension the dimension to stage it in
     * @param origin where the asker stands
     * @param yawDegrees which way they face
     * @param player the player who asked
     */
    public ScenarioStartRequest(DimensionKey dimension, WorldPoint origin, float yawDegrees, Optional<UUID> player) {
        this(dimension, origin, yawDegrees, player, OptionalInt.empty());
    }
}
