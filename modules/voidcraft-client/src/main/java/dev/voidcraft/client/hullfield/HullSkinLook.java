package dev.voidcraft.client.hullfield;

import dev.voidcraft.contract.hullfield.HullFieldEventProjection;
import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;
import java.util.Optional;

/**
 * Where ADR-0148's polarization and its moments lie on a {@link HullSkin}, face by face, and how the renderer's CPU
 * path draws them. Its GPU path ({@code voidcraft:hull_light}) decides where they lie by the same arithmetic, per
 * vertex; {@code HullArmourShaderTest} holds the two together (Issue #600). What they look like there is
 * {@link HullArmourLook}'s and the shader's.
 *
 * <p>Nothing here decides protection. The fronts come from the server's activation ages and spread speed; the bands
 * and states from its sections; the moments from its events.
 */
public final class HullSkinLook {

    /** How fast polarization spreads, in blocks a tick: the server's own rate ({@code HullFieldSystem}). */
    public static final double SPREAD_BLOCKS_PER_TICK = 0.6;
    /** The server counts a cell reached half a block before its centre ({@code HullFieldSystem#reached}). */
    public static final double REACH_TOLERANCE = 0.5;
    /** The bright band just behind a spreading front, in blocks. */
    public static final double FRONT_BAND = 2.5;
    /** How long the skin takes to fade after polarization is switched off, in ticks. */
    public static final int COLLAPSE_TICKS = 20;
    /** Polarization's colour. */
    public static final int BLUE = 0x4FB8FF;
    /** A camouflaged or cloaked ship's colour. */
    public static final int VIOLET = 0xC9B6FF;
    /** A failure's colour. */
    public static final int AMBER = 0xFFB347;

    private static final ShieldRegion[] REGION_OF_DIRECTION = new ShieldRegion[HullSkin.DIRECTIONS.length];

    static {
        for (int direction = 0; direction < HullSkin.DIRECTIONS.length; direction++) {
            int[] n = HullSkin.DIRECTIONS[direction];
            ShieldRegion best = ShieldRegion.FORWARD;
            double bestDot = -2;
            for (ShieldRegion region : ShieldRegion.values()) {
                double dot = region.outwardAxis().x() * n[0] + region.outwardAxis().y() * n[1]
                        + region.outwardAxis().z() * n[2];
                if (dot > bestDot) {
                    bestDot = dot;
                    best = region;
                }
            }
            REGION_OF_DIRECTION[direction] = best;
        }
    }

    private HullSkinLook() {
    }

    /**
     * The section a face looks out of: the region whose outward axis is the face's normal.
     *
     * @param direction a face direction, an index into {@link HullSkin#DIRECTIONS}
     * @return its section
     */
    public static ShieldRegion regionOf(int direction) {
        return REGION_OF_DIRECTION[direction];
    }

    /**
     * A section's resting glow.
     *
     * @param section the section, null when the state names none
     * @return the alpha of its idle skin before the shimmer
     */
    public static double base(HullFieldStateProjection.Section section) {
        if (section == null) {
            return 0.14;
        }
        return switch (section.band()) {
            case STRONG -> 0.34;
            case FAIR -> 0.25;
            case LOW -> 0.15;
            case DEPLETED -> 0.06;
        };
    }

    /**
     * Whether a section flickers: weak or failing.
     *
     * @param section the section, null when the state names none
     * @return true to flicker
     */
    public static boolean flickers(HullFieldStateProjection.Section section) {
        return section != null && (section.band() == HullFieldBand.LOW || section.band() == HullFieldBand.DEPLETED
                || section.state() == SectionState.FAILING);
    }

    /**
     * The flicker of a weak section.
     *
     * @param now the client time, in ticks
     * @param seed a per-face seed
     * @return a factor in [0.35, 1]
     */
    public static double flicker(double now, double seed) {
        double phase = Math.sin(now * 0.9 + seed) * Math.sin(now * 0.37 + seed * 0.5);
        return 0.35 + 0.65 * Math.abs(phase);
    }

    /**
     * One emitter's front: how far from its cell the server's spreading energy has reached, or a negative value when
     * this emitter lights nothing (offline, or polarization off).
     *
     * @param now the client time, in ticks
     * @param start the client tick its spread began
     * @param online whether it is working
     * @param activationAge the age the state carried
     * @return the front's distance, in blocks
     */
    public static double front(double now, double start, boolean online, int activationAge) {
        if (!online || activationAge >= HullFieldStateProjection.MAX_AGE) {
            return -1.0;
        }
        return Math.max(0.0, now - start) * SPREAD_BLOCKS_PER_TICK + REACH_TOLERANCE;
    }

    /**
     * One frame's polarization over one skin.
     *
     * @param now the client time, in ticks
     * @param emitters the emitters the latest state names, each with its reach
     * @param fronts each emitter's {@link #front}, in the same order
     * @param base each face direction's {@link #base}
     * @param flicker each face direction's {@link #flickers}
     * @param fade 1 while polarized; falling to 0 over {@link #COLLAPSE_TICKS} after it is switched off
     */
    public record Polarization(double now, HullSkin.Emitter[] emitters, double[] fronts, double[] base,
            boolean[] flicker, double fade) {

        public Polarization {
            Objects.requireNonNull(emitters, "emitters");
            Objects.requireNonNull(fronts, "fronts");
            Objects.requireNonNull(base, "base");
            Objects.requireNonNull(flicker, "flicker");
            if (base.length != HullSkin.DIRECTIONS.length || flicker.length != HullSkin.DIRECTIONS.length) {
                throw new IllegalArgumentException("one value a face direction");
            }
            if (fronts.length != emitters.length) {
                throw new IllegalArgumentException("one front an emitter");
            }
        }
    }

    /**
     * The fade of a polarization being switched off.
     *
     * @param ticksSinceOff client ticks since the state stopped saying polarized; negative while it still does
     * @return 1 while polarized, falling linearly to 0 over {@link #COLLAPSE_TICKS}
     */
    public static double collapse(double ticksSinceOff) {
        if (ticksSinceOff <= 0) {
            return 1.0;
        }
        return Math.max(0.0, 1.0 - ticksSinceOff / COLLAPSE_TICKS);
    }

    /**
     * The polarization's alpha on one face.
     *
     * @param skin the skin
     * @param face the face
     * @param frame this frame
     * @return its alpha, or a negative value when no emitter's energy has reached it (nothing is drawn)
     */
    public static double polarization(HullSkin skin, int face, Polarization frame) {
        double behind = Double.MAX_VALUE;
        boolean reached = false;
        double[] fronts = frame.fronts();
        HullSkin.Emitter[] emitters = frame.emitters();
        for (int e = 0; e < fronts.length; e++) {
            if (fronts[e] < 0) {
                continue;
            }
            float distance = skin.distance(emitters[e], face);
            if (distance == HullSkin.UNREACHED || fronts[e] < distance) {
                continue;
            }
            reached = true;
            behind = Math.min(behind, fronts[e] - distance);
        }
        if (!reached) {
            return -1.0;
        }
        int direction = skin.direction(face);
        int lx = skin.x(face) - skin.originX();
        int ly = skin.y(face) - skin.originY();
        int lz = skin.z(face) - skin.originZ();
        double base = frame.base()[direction];
        if (frame.flicker()[direction]) {
            base *= flicker(frame.now(), lx * 31 + lz * 17);
        }
        double shimmer = 0.75 + 0.25 * Math.sin(frame.now() * 0.12 + (lx + ly + lz) * 0.6);
        double alpha = base * shimmer;
        if (behind < FRONT_BAND) {
            alpha += 0.70 * (1.0 - behind / FRONT_BAND);
        }
        return alpha * frame.fade();
    }

    /**
     * One moment's mark on the skin: a ring travelling outward (an impact) or a disc (the rest).
     *
     * @param x its centre, ship-local
     * @param y its centre, ship-local
     * @param z its centre, ship-local
     * @param reach the ring's radius, or the disc's
     * @param strength its peak alpha
     * @param ring true for a travelling ring, false for a disc fading to its edge
     * @param fade a ring's fade with age
     * @param rgb its colour
     * @param age its age, in ticks
     * @param size how big the hit is, {@link HullArmourLook#bite}; 0 for a disc
     */
    public record Ripple(double x, double y, double z, double reach, double strength, boolean ring, double fade,
            int rgb, double age, double size) {
    }

    /**
     * The mark a moment leaves on the skin at an age, if it leaves one.
     *
     * @param kind the moment
     * @param point where it happened, ship-local
     * @param age its age, in ticks
     * @param now the client time, in ticks
     * @param size how big the hit is, {@link HullArmourLook#bite}
     * @return the ripple, empty when it leaves none (now)
     */
    public static Optional<Ripple> ripple(HullFieldEventProjection.Kind kind, double[] point, double age, double now,
            double size) {
        if (age < 0 || age > HullFieldClientStore.EFFECT_TICKS) {
            return Optional.empty();
        }
        return switch (kind) {
            case POLARIZED_IMPACT -> Optional.of(new Ripple(point[0], point[1], point[2],
                    1.0 + age * (0.3 + 0.5 * size), 0.7, true, 1.0 - age / HullFieldClientStore.EFFECT_TICKS, BLUE, age,
                    size));
            case CLOAKED_HIT -> age > 10 ? Optional.empty() : Optional.of(new Ripple(point[0], point[1], point[2], 3.0,
                    0.5 * (1.0 - age / 10.0), false, 1.0, VIOLET, age, 0.0));
            case FIRE_EXPOSURE -> Optional.of(new Ripple(point[0], point[1], point[2], 2.0 + age * 0.2, 0.4, false,
                    1.0, VIOLET, age, 0.0));
            case EMITTER_FAILURE -> Optional.of(new Ripple(point[0], point[1], point[2], 1.5, 0.6 * flicker(now, 7),
                    false, 1.0, AMBER, age, 0.0));
            default -> Optional.empty();
        };
    }

    /**
     * A ripple's alpha on one face.
     *
     * @param ripple the ripple
     * @param skin the skin
     * @param face the face
     * @return its alpha, 0 where it leaves no mark
     */
    public static double ripple(Ripple ripple, HullSkin skin, int face) {
        double dx = skin.x(face) + 0.5 - ripple.x();
        double dy = skin.y(face) + 0.5 - ripple.y();
        double dz = skin.z(face) + 0.5 - ripple.z();
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double ring = ripple.ring()
                ? Math.max(0.0, 1.0 - Math.abs(d - ripple.reach()) / 1.2) * ripple.fade()
                : Math.max(0.0, 1.0 - d / ripple.reach());
        if (ring <= 0.02) {
            return 0.0;
        }
        return ripple.strength() * ring;
    }
}
