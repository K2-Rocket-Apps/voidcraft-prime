package dev.voidcraft.client.collision;

import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.collision.CollisionCue.Fracture;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.SplittableRandom;

/**
 * Issue #683 (E1): the particles one collision event asks for, in the struck ship's own coordinates, before the
 * renderer carries them into the world with her current transform.
 *
 * <p>Every event is constant-bounded: {@link #requested} asks at most {@link #MAX_PER_EVENT} particles whatever the
 * hull's size, the shared hull-spark budget grants what the frame can afford, and {@link #plan} lays out exactly the
 * granted number. A scrape spreads its grant over at most {@link #SCRAPE_SAMPLES} points along its track. Kinds whose
 * presentation belongs to another system (a shield contact draws the shield's own impact, polarized plating its own
 * shimmer) ask for nothing here. The layout is seeded from the event itself, so two clients draw the same burst.
 */
public final class CollisionEffectPlan {
    /** The most particles one event asks for. */
    public static final int MAX_PER_EVENT = 16;
    /** The most points along a scrape's track. */
    public static final int SCRAPE_SAMPLES = 8;
    /** How fast a particle leaves the hull, blocks a tick. */
    public static final double SPEED = 0.14;

    /** What to draw. */
    public enum Particle {
        /** A bright spark. */
        SPARK,
        /** Grey dust and smoke. */
        DUST,
        /** A puff of escaping air. */
        PUFF,
        /** Fragment from a broken block, textured by its original material. */
        SHARD,
        /** Dust rolling out of a ground impact. */
        PLUME
    }

    /**
     * One particle, ship-local.
     *
     * @param particle what
     * @param at where
     * @param velocity its initial velocity, blocks a tick
     */
    public record Spawn(Particle particle, ModelPoint at, ModelVector velocity) {
        public Spawn {
            Objects.requireNonNull(particle, "particle");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(velocity, "velocity");
        }
    }

    /** Preserve impact location with non-flashing dust when flashes are reduced. */
    public static Particle visible(Particle particle, boolean flashReduced) {
        return flashReduced && particle == Particle.SPARK ? Particle.DUST : particle;
    }

    private CollisionEffectPlan() {
    }

    /**
     * @param kind what happened
     * @param band how hard
     * @return how many particles it asks the budget for, zero to {@link #MAX_PER_EVENT}
     */
    public static int requested(CollisionCue.Kind kind, CollisionCue.Band band) {
        return switch (kind) {
            case CRUSH -> 4 + 4 * band.ordinal();
            case SCRAPE -> Math.min(MAX_PER_EVENT, SCRAPE_SAMPLES + 2 * band.ordinal());
            case BREACH -> 6;
            case CONTACT_CUE -> 2;
            case SHIELD_CONTACT, FIELD_ABSORB, STRUCTURAL_LOAD, GEAR_FAILURE -> 0;
        };
    }

    /**
     * @param kind what happened
     * @param anchor where, ship-local
     * @param normal the struck surface's outward direction
     * @param pathEnd a scrape's track end
     * @param granted how many particles the budget granted
     * @param seed the event's own seed
     * @return exactly {@code min(granted, requested)} spawns, or none for a kind drawn elsewhere
     */
    public static List<Spawn> plan(CollisionCue.Kind kind, CollisionCue.Band band, ModelPoint anchor,
            ModelVector normal, Optional<ModelPoint> pathEnd, int granted, long seed) {
        return plan(kind, band, anchor, normal, pathEnd, granted, seed, Fracture.NONE, CollisionCue.Against.SHIP);
    }

    /** Fragments and ground dust share the same grant as the sparks and smoke they replace. */
    public static List<Spawn> plan(CollisionCue.Kind kind, CollisionCue.Band band, ModelPoint anchor,
            ModelVector normal, Optional<ModelPoint> pathEnd, int granted, long seed, Fracture fracture,
            CollisionCue.Against against) {
        fracture.validate(kind);
        int count = Math.max(0, Math.min(granted, requested(kind, band)));
        if (count == 0) {
            return List.of();
        }
        SplittableRandom random = new SplittableRandom(seed);
        List<Spawn> spawns = new ArrayList<>(count);
        ModelPoint end = pathEnd.orElse(anchor);
        ModelVector track = end.minus(anchor);
        ModelVector tangent = track.minus(normal.scaled(track.dot(normal)));
        // Track length is metres per tick, capped at six on the server. Keep a short, fast wake.
        ModelVector wake = tangent.scaled(0.23);
        boolean ground = against == CollisionCue.Against.GROUND && band.compareTo(CollisionCue.Band.HEAVY) >= 0;
        int samples = kind == CollisionCue.Kind.SCRAPE ? Math.min(SCRAPE_SAMPLES, count) : 1;
        for (int i = 0; i < count; i++) {
            double t = samples <= 1 ? 0 : (double) (i % samples) / (samples - 1);
            ModelPoint at = new ModelPoint(anchor.x() + (end.x() - anchor.x()) * t,
                    anchor.y() + (end.y() - anchor.y()) * t, anchor.z() + (end.z() - anchor.z()) * t);
            Particle particle = switch (kind) {
                case CRUSH -> i % 3 == 2 ? Particle.DUST : Particle.SPARK;
                case SCRAPE -> Particle.SPARK;
                case BREACH -> Particle.PUFF;
                default -> Particle.DUST;
            };
            if (fracture != Fracture.NONE && i % 3 == 0) {
                particle = Particle.SHARD;
                at = anchor;
            } else if (ground && kind == CollisionCue.Kind.CRUSH && i % 3 == 1) {
                particle = Particle.PLUME;
            } else if (particle == Particle.SPARK && (fracture == Fracture.GLASS || fracture == Fracture.STONE
                    || fracture == Fracture.OTHER)) {
                particle = Particle.DUST;
            }
            // Keep scatter tangential so even a diagonal normal sends sparks out through the face.
            ModelVector scatter = new ModelVector(random.nextDouble(-1, 1), random.nextDouble(-1, 1),
                    random.nextDouble(-1, 1));
            ModelVector spread = scatter.minus(normal.scaled(scatter.dot(normal)));
            ModelVector velocity = switch (particle) {
                case SHARD -> normal.scaled(0.28 + band.ordinal() * 0.35).plus(spread.scaled(0.38)).plus(wake);
                case PLUME -> normal.scaled(-0.12).plus(spread.scaled(0.55));
                case SPARK -> normal.scaled(SPEED).plus(spread.scaled(SPEED)).plus(wake);
                default -> normal.scaled(SPEED).plus(spread.scaled(SPEED * 0.5));
            };
            spawns.add(new Spawn(particle, at, velocity));
        }
        return List.copyOf(spawns);
    }
}
