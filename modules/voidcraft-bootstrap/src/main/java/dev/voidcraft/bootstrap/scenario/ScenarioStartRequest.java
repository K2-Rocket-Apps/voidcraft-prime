package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Who asked for a scenario, and from where.
 *
 * @param dimension the dimension to stage it in
 * @param origin where the asker stands, or the position the console named
 * @param yawDegrees which way they face, in Minecraft's convention; the arena is tried there first
 * @param player the player who asked, who becomes the observer; empty from the console
 */
public record ScenarioStartRequest(DimensionKey dimension, WorldPoint origin, float yawDegrees, Optional<UUID> player) {

    public ScenarioStartRequest {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(player, "player");
    }
}
