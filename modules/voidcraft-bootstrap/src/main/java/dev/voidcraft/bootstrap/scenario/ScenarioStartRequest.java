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
        DimensionKey dimension, WorldPoint origin, float yawDegrees, Optional<UUID> player, OptionalInt size) {

    public ScenarioStartRequest {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(size, "size");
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
