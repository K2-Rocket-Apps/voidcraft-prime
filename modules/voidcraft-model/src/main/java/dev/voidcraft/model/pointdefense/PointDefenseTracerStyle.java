package dev.voidcraft.model.pointdefense;

/**
 * Fixed presentation constants for point-defense tracer fire: how a burst is built, how each streak
 * is drawn, and what bounds the whole of it.
 *
 * <p>This is the point-defense twin of {@code WeaponTracerStyle}, and it exists as its own table
 * because the two effects are different things and share no constant worth sharing. A beam is one
 * long line that appears and fades; a point-defense burst is several short bright dashes that
 * <i>travel</i>, one after another, from a mount to the round it is shooting at. Nothing here decides
 * whether a shot was fired, what it fired at, or whether it stopped it — all three arrive already
 * committed from the server, and this class only says how to show them.
 *
 * <p><b>What tells it apart from a beam</b> is pinned by {@code PointDefenseTracerStyleTest} rather
 * than left to taste: a streak is thinner than either beam kind's core and glow, it is shorter than
 * any beam is drawn, it is a colour a fixed distance from either beam's, and a burst is several of
 * them. The motion is the other half of it and needs no constant to say so.
 *
 * <p><b>What bounds the work.</b> The live-burst cap is this effect's own and is separate from
 * {@code WeaponTracerStyle#MAX_ACTIVE_TRACERS} by construction: point defense is stored in its own
 * store and drawn from its own quads, so a busy array can only ever evict other point-defense
 * bursts, never a beam. The worst case is stated in quads, {@link #MAX_QUADS_PER_FRAME}, and derived
 * from the cap rather than stated beside it. A streak is a dash a few centimetres wide and
 * {@value #STREAK_LENGTH_METRES} metres long, so the fill it costs is small next to one long beam's;
 * it is the vertex count, not the fill, that this cap bounds.
 *
 * <p>The cap is sized against load rather than picked. A mount is limited by its own heat to about
 * 1.3 engagements a second at most ({@code PointDefenseTuning}'s 30 heat per engagement against 2
 * shed per tick), a burst is on screen for a quarter of a second, so a sixteen-mount array keeps
 * about five bursts alive at once. {@value #MAX_ACTIVE_BURSTS} is several times that, which is the
 * room a few ships in view need.
 */
public final class PointDefenseTracerStyle {

    /** How many streaks one burst throws. More than two, because one dash is a beam. */
    public static final int TRACERS_PER_BURST = 4;

    /** The gap between one streak leaving the muzzle and the next, in client ticks. */
    public static final double STAGGER_TICKS = 0.5;

    /** How fast a streak travels, in metres per client tick: 800 m/s, far faster than any round. */
    public static final double SPEED_METRES_PER_TICK = 40.0;

    /** How long a streak's lit dash is, in metres. Short, where a beam spans its whole path. */
    public static final double STREAK_LENGTH_METRES = 3.0;

    /** Half the width of the hot inner dash, in metres. Thinner than either beam's core. */
    public static final double CORE_HALF_WIDTH_METRES = 0.02;

    /** Half the width of the coloured outer dash, in metres. Thinner than either beam's glow. */
    public static final double GLOW_HALF_WIDTH_METRES = 0.06;

    /** Half the muzzle flash billboard's edge, in metres. */
    public static final double MUZZLE_FLASH_HALF_SIZE_METRES = 0.18;

    /** How many client ticks the muzzle flash stays visible; shorter than any burst. */
    public static final int MUZZLE_FLASH_LIFETIME_TICKS = 2;

    /** Packed ARGB of the hot inner dash: near-white with a green cast. */
    public static final int CORE_COLOR_ARGB = 0xFFF2FFF0;

    /**
     * Packed ARGB of the outer dash: a tracer green. The beams are cyan and orange, and this is a
     * colour a long way from both.
     */
    public static final int GLOW_COLOR_ARGB = 0xFF5CFF7A;

    /** The core's share of the streak's alpha, in {@code (0, 1]}. */
    public static final double CORE_ALPHA_SCALE = 1.0;

    /** The glow's share of the streak's alpha; below the core's, so the core reads as hotter. */
    public static final double GLOW_ALPHA_SCALE = 0.6;

    /**
     * How far, in metres, a hit's streaks may stray from the round they converge on. Small: a
     * committed hit is drawn as an arrival.
     */
    public static final double HIT_SPREAD_METRES = 0.15;

    /**
     * How far, in metres, a miss's streaks are aimed off the round. At least half of this is always
     * used, so a miss visibly passes by rather than grazing the target.
     */
    public static final double MISS_SPREAD_METRES = 2.5;

    /** How far past the round, as a multiple of the distance to it, a miss's streaks fly on. */
    public static final double MISS_OVERSHOOT = 1.6;

    /**
     * The shortest shot drawn, in metres. A target closer than this to the muzzle has no direction
     * to draw a streak along.
     */
    public static final double MIN_SHOT_RANGE_METRES = 0.5;

    /**
     * The longest shot drawn, in metres: twice the engagement range a mount is tuned for. A shot the
     * server can never produce is dropped rather than drawn, and this stays inside the broadcast
     * interest radius, past which a server never tells a client about anything.
     */
    public static final double MAX_SHOT_RANGE_METRES = 128.0;

    /** The range at or past which only the core is drawn, in metres. */
    public static final double LOD_CORE_ONLY_METRES = 96.0;

    /**
     * The most shots one ship's volley carries, which is what the domain event, the wire, and the
     * client all bound themselves to. One number here rather than a copy in each, so a change that
     * widens one cannot leave another silently truncating.
     */
    public static final int MAX_SHOTS_PER_VOLLEY = 64;

    /** The most bursts ever held live at once. Point defense's own budget, separate from the beams'. */
    public static final int MAX_ACTIVE_BURSTS = 32;

    /** Quads one streak contributes: its glow and its core. */
    public static final int QUADS_PER_STREAK = 2;

    /** Quads a burst's muzzle flash contributes. */
    public static final int MUZZLE_FLASH_QUADS = 1;

    /** Quads one burst contributes at full detail. */
    public static final int QUADS_PER_BURST = TRACERS_PER_BURST * QUADS_PER_STREAK + MUZZLE_FLASH_QUADS;

    /** The per-frame quad worst case that follows. Derived, so the two can never drift apart. */
    public static final int MAX_QUADS_PER_FRAME = MAX_ACTIVE_BURSTS * QUADS_PER_BURST;

    /**
     * How far, in RGB Euclidean distance, this effect's glow colour is required to sit from every
     * beam kind's. Pinned by a test: a side-by-side of a beam and a burst must not depend on
     * anyone's eye for colour.
     */
    public static final double MINIMUM_COLOUR_DISTANCE_FROM_A_BEAM = 120.0;

    private PointDefenseTracerStyle() {
    }
}
