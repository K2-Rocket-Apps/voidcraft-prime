package dev.voidcraft.contract.collision;

import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/**
 * One collision moment as a client is told it (Issue #683, E1, {@code voidcraft:collision_event}): the ship by her
 * client-facing id, never her server key, and the anchor, normal and track end in her ship-local coordinates.
 *
 * @param engineId the ship's client-facing id
 * @param generation the episode's boot generation
 * @param ordinal the episode's number in that generation
 * @param kind what happened
 * @param anchor where, ship-local
 * @param normal the struck surface's outward direction, ship-local
 * @param band how hard
 * @param pathEnd a scrape's track end, ship-local; empty otherwise
 * @param tick the simulation tick it committed on
 * @param against what the hull met (wire version 2, Issue #684)
 * @param fracture material of the failed cell, or NONE
 */
public record CollisionEventProjection(long engineId, long generation, long ordinal, CollisionCue.Kind kind,
        ModelPoint anchor, ModelVector normal, CollisionCue.Band band, Optional<ModelPoint> pathEnd, long tick,
        CollisionCue.Against against, CollisionCue.Fracture fracture) {

    /**
     * An event against another ship.
     *
     * @param engineId the ship's client-facing id
     * @param generation the episode's boot generation
     * @param ordinal the episode's number
     * @param kind what happened
     * @param anchor where, ship-local
     * @param normal the outward direction, ship-local
     * @param band how hard
     * @param pathEnd a scrape's track end
     * @param tick the commit tick
     */
    public CollisionEventProjection(long engineId, long generation, long ordinal, CollisionCue.Kind kind,
            ModelPoint anchor, ModelVector normal, CollisionCue.Band band, Optional<ModelPoint> pathEnd, long tick) {
        this(engineId, generation, ordinal, kind, anchor, normal, band, pathEnd, tick, CollisionCue.Against.SHIP,
                CollisionCue.Fracture.NONE);
    }

    public CollisionEventProjection {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(normal, "normal");
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(pathEnd, "pathEnd");
        Objects.requireNonNull(against, "against");
        Objects.requireNonNull(fracture, "fracture").validate(kind);
        if (generation <= 0 || ordinal <= 0 || tick < 0) {
            throw new IllegalArgumentException("event out of range");
        }
    }

    /**
     * @param engineId the ship's client-facing id
     * @param cue the committed cue
     * @return the cue as the client is told it
     */
    public static CollisionEventProjection of(long engineId, CollisionCue cue) {
        return new CollisionEventProjection(engineId, cue.episode().generation(), cue.episode().ordinal(), cue.kind(),
                cue.anchor(), cue.normal(), cue.band(), cue.pathEnd(), cue.tick(), cue.against(), cue.fracture());
    }
}
