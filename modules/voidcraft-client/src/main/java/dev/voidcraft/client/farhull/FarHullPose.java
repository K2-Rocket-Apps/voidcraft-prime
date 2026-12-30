package dev.voidcraft.client.farhull;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Where a far hull is drawn this frame: her model anchor at her world anchor, turned by her rotation. A ship-local
 * point {@code p} is drawn at {@code worldAnchor + rotation * (p - modelAnchor)}, the engine's own transform (scale 1).
 *
 * @param worldAnchor where her model anchor stands in the world
 * @param modelAnchor her model anchor, ship-local
 * @param rotation her orientation
 */
public record FarHullPose(WorldPoint worldAnchor, ModelPoint modelAnchor, Rotation rotation) {

    public FarHullPose {
        Objects.requireNonNull(worldAnchor, "worldAnchor");
        Objects.requireNonNull(modelAnchor, "modelAnchor");
        Objects.requireNonNull(rotation, "rotation");
    }
}
