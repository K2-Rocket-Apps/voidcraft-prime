package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.ContactAuthorization;
import dev.voidcraft.model.collision.ContactTrace;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #650 (B3): how a ship met the world, named from what was measured: the contact's normal, its closing and
 * sliding speed at the contact point, the authorization the episode opened under and the world cell's own material
 * and collision shape. It decides no work and admits no pulse: ContactMath (#646) and the episode book (#647) do that,
 * and #649's planner decides the cells. It exists so a landing, a scrape, a rest, a wall and an overhang are told
 * apart in diagnostics and by the consumers that must treat them differently (#651), with no speed threshold of its
 * own standing in for a mechanical decision.
 */
public final class GroundContactPolicy {
    /** Below this closing speed at the contact point the bodies are resting on each other (the A2 noise floor). */
    public static final double REST_CLOSING_SPEED = 0.25;
    /** A contact sliding this many times faster than it closes is a slide or scrape, not an impact. */
    public static final double SLIDE_RATIO = 3.0;
    /** Normal y above which (within about 25 degrees) the world is beneath the ship, and below whose negative above. */
    public static final double FLOOR_COSINE = 0.9;
    /** Normal |y| below which the world is beside the ship (a wall). */
    public static final double WALL_COSINE = 0.3;
    /** Minecraft hardness at or below which ground gives (dirt 0.5, sand 0.5, grass 0.6, snow 0.2, gravel 0.6). */
    public static final double SOFT_HARDNESS = 0.6;

    /** What the contact was. */
    public enum Kind {
        /** Closing speed at the noise floor: support, not impact. */
        REST,
        /** Mostly tangential: a slide or scrape along the surface. */
        SLIDE,
        /** Closing onto a surface beneath the ship: a landing or a ground crash, by its work. */
        FLOOR_IMPACT,
        /** Closing onto a surface beside the ship. */
        WALL_IMPACT,
        /** Closing onto a surface above the ship: an overhang struck from below. */
        OVERHEAD_IMPACT,
        /** Closing onto an inclined surface, or an inclined ship onto the ground. */
        SLOPE_IMPACT,
        /** An authorized pad, clamp, dock or bay held her (#664). */
        SUPPORTED,
        /** A teleport, assembly, dimension change or initial overlap (#664 recovery). */
        TRANSIENT,
        /** The contact was not against terrain, or its kinematics were not solved. */
        UNKNOWN
    }

    /** Which way the world faced the ship at the contact. */
    public enum Facing { FLOOR, WALL, CEILING, SLOPE }

    /** What the world cell was made of, from its own material and shape. */
    public enum Surface {
        /** Ground that gives: dirt, sand, grass, snow, gravel. */
        SOFT,
        /** A full-cell hard surface: stone and the like. */
        RIGID,
        /** A slab, stair, fence or other partial collision shape: never treated as a flat floor. */
        PARTIAL,
        /** An unbreakable block (bedrock, barriers): hardness below zero. */
        UNBREAKABLE,
        /** No collision shape (a fluid or decoration): nothing to strike. */
        NONE,
        /** Not read: unloaded, refused or not asked. Never treated as air. */
        UNKNOWN
    }

    /**
     * One contact, named.
     *
     * @param kind what happened
     * @param facing which way the world faced the ship
     * @param surface what it was made of
     * @param closingSpeed closing speed at the contact point, m/s
     * @param slipSpeed sliding speed at the contact point, m/s
     */
    public record Ground(Kind kind, Facing facing, Surface surface, double closingSpeed, double slipSpeed) {
        public Ground {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(surface, "surface");
        }

        /** The inspector's line. */
        public String describe() {
            return String.format(Locale.ROOT, "%s facing=%s surface=%s closing=%.3f m/s sliding=%.3f m/s", kind,
                    facing, surface, closingSpeed, slipSpeed);
        }
    }

    private GroundContactPolicy() {
    }

    /**
     * Name one terrain contact.
     *
     * @param witness the validated witness the episode opened on
     * @param trace its solved kinematics, empty when ContactMath refused
     * @param authorization how the episode was classified (#664)
     * @param material the world cell's material, empty when it was not read
     * @return the named contact
     */
    public static Ground classify(CollisionWitness witness, Optional<ContactTrace> trace,
            ContactAuthorization authorization, Optional<CollisionMaterialPort.Sample> material) {
        Objects.requireNonNull(witness, "witness");
        Objects.requireNonNull(trace, "trace");
        Objects.requireNonNull(authorization, "authorization");
        Objects.requireNonNull(material, "material");
        double normalY = trace.map(t -> t.normalBToA().y()).orElse(witness.normal().y());
        Facing facing = normalY >= FLOOR_COSINE ? Facing.FLOOR : normalY <= -FLOOR_COSINE ? Facing.CEILING
                : Math.abs(normalY) <= WALL_COSINE ? Facing.WALL : Facing.SLOPE;
        Surface surface = surface(material);
        double closing = trace.map(ContactTrace::closingSpeed).orElse(witness.closingSpeed());
        double slip = trace.map(ContactTrace::slipSpeed).orElse(0.0);
        Kind kind;
        if (!(witness.bodyB() instanceof CollisionWitness.Terrain) || trace.isEmpty()) {
            kind = Kind.UNKNOWN;
        } else if (authorization.kind() == ContactAuthorization.Kind.RECOVERY) {
            kind = Kind.TRANSIENT;
        } else if (authorization.kind().soft()) {
            kind = Kind.SUPPORTED;
        } else if (closing < REST_CLOSING_SPEED) {
            kind = Kind.REST;
        } else if (slip > SLIDE_RATIO * closing) {
            kind = Kind.SLIDE;
        } else {
            kind = switch (facing) {
                case FLOOR -> Kind.FLOOR_IMPACT;
                case WALL -> Kind.WALL_IMPACT;
                case CEILING -> Kind.OVERHEAD_IMPACT;
                case SLOPE -> Kind.SLOPE_IMPACT;
            };
        }
        return new Ground(kind, facing, surface, closing, slip);
    }

    /**
     * What a world cell is made of, from its material sample.
     *
     * @param material the sample, empty when not read
     * @return the surface
     */
    public static Surface surface(Optional<CollisionMaterialPort.Sample> material) {
        if (material.isEmpty()) {
            return Surface.UNKNOWN;
        }
        CollisionMaterialPort.Sample sample = material.get();
        if (!sample.contact()) {
            return Surface.NONE;
        }
        if (sample.hardness() < 0) {
            return Surface.UNBREAKABLE;
        }
        boolean full = sample.shape().size() == 1 && sample.shape().get(0).equals(BlockCollisionBox.FULL_CELL);
        if (!full) {
            return Surface.PARTIAL;
        }
        return sample.hardness() <= SOFT_HARDNESS ? Surface.SOFT : Surface.RIGID;
    }
}
