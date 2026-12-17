package dev.voidcraft.model.collision;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/**
 * One committed collision outcome for the players near it (Issue #683, E1; master plan sections 12.1 and 12.2).
 *
 * <p>A cue is made only after the slice it describes committed (or, for {@link Kind#CONTACT_CUE}, for the explicit
 * non-destructive contact of section 12.4). A rolled-back, refused or protected plan makes none. The anchor and the
 * normal are ship-local (shipyard) coordinates of {@code ship}, so the client carries them with her as she turns.
 *
 * @param ship the ship the effect is drawn on
 * @param episode the episode it came from
 * @param kind what happened
 * @param anchor where, ship-local: a broken cell centre, or the patch centre when no cell broke
 * @param normal the outward direction of the struck surface, ship-local and unit length
 * @param band how hard
 * @param pathEnd a scrape's track end, ship-local; empty for every other kind
 * @param tick the simulation tick it committed on
 * @param against what the hull met: the ground or another ship (Issue #684 picks a landing's thud by it)
 * @param fracture the failed material at the anchor, if any
 */
public record CollisionCue(ShipKey ship, EpisodeId episode, Kind kind, ModelPoint anchor, ModelVector normal,
        Band band, Optional<ModelPoint> pathEnd, long tick, Against against, Fracture fracture) {

    /** Coarse presentation class only. No block identity, inventory or subsystem id goes on the wire. */
    public enum Fracture {
        NONE, PLATING, ARMOR, GLASS, MACHINERY, STONE, OTHER;

        public void validate(Kind kind) {
            if (this != NONE && kind != Kind.CRUSH && kind != Kind.SCRAPE) {
                throw new IllegalArgumentException("fracture without structural damage");
            }
        }
    }

    /** What the struck hull met. */
    public enum Against {
        /** Terrain, a world block or anything the episode held as the fixed world. */
        GROUND,
        /** Another ship. */
        SHIP
    }

    /**
     * A cue against another ship, as E1 first made them.
     *
     * @param ship the ship the effect is drawn on
     * @param episode the episode it came from
     * @param kind what happened
     * @param anchor where, ship-local
     * @param normal the outward direction, ship-local
     * @param band how hard
     * @param pathEnd a scrape's track end
     * @param tick the commit tick
     */
    public CollisionCue(ShipKey ship, EpisodeId episode, Kind kind, ModelPoint anchor, ModelVector normal,
            Band band, Optional<ModelPoint> pathEnd, long tick) {
        this(ship, episode, kind, anchor, normal, band, pathEnd, tick, Against.SHIP, Fracture.NONE);
    }

    /** What happened, one per row of master plan section 12.2 that this channel carries. */
    public enum Kind {
        /** Cells crushed by an impact: sparks and dust at the patch. */
        CRUSH,
        /** Cells worn by a slide: a spark trail along the track. */
        SCRAPE,
        /** The hull was opened to space or air: a puff where it opened. */
        BREACH,
        /** A contact that damaged nothing (section 12.4): a brief scuff. */
        CONTACT_CUE,
        /** A shield bubble took the body (C5/C6). */
        SHIELD_CONTACT,
        /** Polarized plating absorbed the blow (C7). */
        FIELD_ABSORB,
        /** Sustained mechanical load, without a fracture. */
        STRUCTURAL_LOAD,
        /** Confirmed failure of landing gear, never inferred from impact intensity. */
        GEAR_FAILURE;

        /** @return whether the effect is decorative and dropped first under pressure (section 15.4) */
        public boolean decorative() {
            return this == CONTACT_CUE;
        }
    }

    /** How hard, from the joules the slice committed. */
    public enum Band {
        LIGHT,
        MODERATE,
        HEAVY,
        SEVERE;

        /** The joules at or above which each band starts: 0, 1 MJ, 10 MJ, 100 MJ. */
        private static final long[] FLOOR = {0, 1_000_000L, 10_000_000L, 100_000_000L};

        /**
         * @param joules the joules the slice committed, zero or more
         * @return its band
         */
        public static Band of(long joules) {
            Band band = LIGHT;
            for (Band candidate : values()) {
                if (joules >= FLOOR[candidate.ordinal()]) {
                    band = candidate;
                }
            }
            return band;
        }
    }

    public CollisionCue {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(episode, "episode");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(normal, "normal");
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(pathEnd, "pathEnd");
        Objects.requireNonNull(against, "against");
        Objects.requireNonNull(fracture, "fracture").validate(kind);
        if (!Double.isFinite(anchor.x()) || !Double.isFinite(anchor.y()) || !Double.isFinite(anchor.z())
                || Math.abs(normal.length() - 1) > 1e-6) {
            throw new IllegalArgumentException("a cue needs a finite anchor and a unit normal");
        }
        if (pathEnd.isPresent() != (kind == Kind.SCRAPE)) {
            throw new IllegalArgumentException("only a scrape carries a track end");
        }
    }
}
