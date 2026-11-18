package dev.voidcraft.model.projectile;

import java.util.Objects;

/**
 * Fixed per-{@link MunitionKind} presentation constants for one guided round: how long and how wide
 * its body is, how big and how bright its engine glow is, and how far out it degrades to that glow
 * alone.
 *
 * <p>The projectile twin of {@code WeaponTracerStyle}: a purely presentational record that lives in
 * the model so the geometry that shapes a round and the renderer that draws it read one table
 * instead of each carrying its own magic numbers. Nothing here decides whether a round exists,
 * where it is, or where it is going — all three arrive already committed from the server, and this
 * record only says how to show them.
 *
 * <p><b>Why a table rather than a model file.</b> Issue #153's performance constraint is that model
 * complexity is fixed per munition kind and no per-round mesh is ever built. A style is therefore a
 * handful of numbers a geometry builder scales one shared pair of quads by; a round costs the same
 * whatever the fire rate, and the per-frame worst case is a function of the live-track cap alone.
 *
 * @param kind which family this style is for
 * @param bodyHalfLengthMetres half the body's length along its own heading, in metres
 * @param bodyHalfWidthMetres half the body's width across that heading, in metres; below the half
 *     length, which is what makes a round read as a round rather than as a plate
 * @param glowHalfSizeMetres half the engine glow billboard's edge, in metres
 * @param bodyColorArgb packed ARGB for the body; a lit hull rather than emitted light
 * @param glowColorArgb packed ARGB for the engine glow; this is where the kind's colour lives, and
 *     it is what makes a round visible against empty space at range
 * @param lodGlowOnlyMetres the range at or past which only the engine glow is drawn
 */
public record MunitionVisualStyle(
        MunitionKind kind,
        double bodyHalfLengthMetres,
        double bodyHalfWidthMetres,
        double glowHalfSizeMetres,
        int bodyColorArgb,
        int glowColorArgb,
        double lodGlowOnlyMetres) {

    /**
     * The furthest a style may keep drawing anything, in metres. It is the broadcast interest
     * radius: past it a server never told this client about the round, so drawing one would be
     * inventing a flight. {@code ProjectileRenderer} passes the transport's own constant rather
     * than this one — the model may not name a transport module — and a test there pins the two
     * together.
     */
    public static final double MAX_LOD_GLOW_ONLY_METRES = 192.0;

    /** Quads one round contributes at {@link ProjectileBodyDetail#FULL}: two body, one glow. */
    public static final int QUADS_PER_ROUND = 3;

    /** Quads one round contributes at {@link ProjectileBodyDetail#GLOW_ONLY}: the glow alone. */
    public static final int QUADS_PER_DISTANT_ROUND = 1;

    /**
     * How a round whose {@link MunitionKind} this client never learned is drawn.
     *
     * <p>A client learns a round's family once, from the one-shot launch event. One that joined, or
     * came into interest, mid-flight has only the snapshot stream, which deliberately carries no
     * munition kind. Drawing such a round as the smaller family is the conservative choice: it
     * cannot make a missile look like a torpedo, only the reverse, and only for a round whose
     * launch this client was never told about.
     */
    public static final MunitionKind DEFAULT_KIND = MunitionKind.MISSILE;

    private static final MunitionVisualStyle TORPEDO = new MunitionVisualStyle(
            MunitionKind.TORPEDO, 1.5, 0.3, 0.5, 0xFFB9C6D4, 0xFF66D9FF, 96.0);

    private static final MunitionVisualStyle MISSILE = new MunitionVisualStyle(
            MunitionKind.MISSILE, 0.7, 0.14, 0.26, 0xFFC9BCA6, 0xFFFFA23C, 64.0);

    /** Provisional Nullstar body: a dark core with a violet glow, refined by the client effects task. */
    private static final MunitionVisualStyle NULLSTAR = new MunitionVisualStyle(
            MunitionKind.NULLSTAR, 1.8, 0.4, 0.9, 0xFF20142E, 0xFFB070FF, 128.0);

    /**
     * A flak shell (Issue #716): a gunmetal body inside an incandescent amber tracer glow. It is no
     * shorter than the {@link #DEFAULT_KIND} fallback, so an unidentified round is never drawn larger
     * than a known one; the flak tracer renderer draws the shell's own per-class size and streak.
     */
    private static final MunitionVisualStyle FLAK = new MunitionVisualStyle(
            MunitionKind.FLAK, 0.7, 0.12, 0.30, 0xFF8E949C, 0xFFFFB347, 48.0);

    public MunitionVisualStyle {
        Objects.requireNonNull(kind, "kind");
        requirePositive(bodyHalfLengthMetres, "bodyHalfLengthMetres");
        requirePositive(bodyHalfWidthMetres, "bodyHalfWidthMetres");
        requirePositive(glowHalfSizeMetres, "glowHalfSizeMetres");
        if (bodyHalfWidthMetres >= bodyHalfLengthMetres) {
            throw new IllegalArgumentException(
                    "a round must be longer than it is wide, got " + bodyHalfLengthMetres
                            + " and " + bodyHalfWidthMetres);
        }
        if (!Double.isFinite(lodGlowOnlyMetres) || lodGlowOnlyMetres <= 0.0
                || lodGlowOnlyMetres >= MAX_LOD_GLOW_ONLY_METRES) {
            throw new IllegalArgumentException(
                    "lodGlowOnlyMetres must be in (0, " + MAX_LOD_GLOW_ONLY_METRES + "), got "
                            + lodGlowOnlyMetres);
        }
    }

    /**
     * The style for one munition family.
     *
     * @param kind the family
     * @return its style
     */
    public static MunitionVisualStyle of(MunitionKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case TORPEDO -> TORPEDO;
            case MISSILE -> MISSILE;
            case NULLSTAR -> NULLSTAR;
            case FLAK -> FLAK;
        };
    }

    /**
     * The style for a munition-kind ordinal as it arrived on the wire, or as a track remembers not
     * having been told one.
     *
     * <p>Defensive by design, like every other ordinal decode in this pipeline: an ordinal from a
     * newer server naming a family this client does not have, and the {@code -1} a track carries
     * when no launch event named one, both resolve to {@link #DEFAULT_KIND} rather than throwing.
     * A round drawn slightly wrong is a far better failure than a renderer that throws every frame.
     *
     * @param munitionKindOrdinal the ordinal, which need not name a known family
     * @return the style to draw with
     */
    public static MunitionVisualStyle forOrdinal(int munitionKindOrdinal) {
        MunitionKind[] kinds = MunitionKind.values();
        if (munitionKindOrdinal < 0 || munitionKindOrdinal >= kinds.length) {
            return of(DEFAULT_KIND);
        }
        return of(kinds[munitionKindOrdinal]);
    }

    private static void requirePositive(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive, got " + value);
        }
    }
}
