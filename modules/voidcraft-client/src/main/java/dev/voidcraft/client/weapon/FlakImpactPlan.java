package dev.voidcraft.client.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.SplittableRandom;

/**
 * The choreography of one committed flak hit (Issue #716, Stage 6), planned once from the hit's seed so every
 * client draws the same thing: a pepper of local flashes and the arcs that jump between them on a shield face, or
 * sparks, ricochets, debris and smoke off a hull, heavy armour and light plating each with a look of their own.
 *
 * <p>Pure: no Minecraft type, no clock. A hit is only ever planned from a server packet sent for a committed
 * damage outcome, so nothing here is drawn for a hit that did not land.
 *
 * <ul>
 *   <li><b>Shield</b>: several small flashes scattered over the struck face around the anchor, a few ticks apart,
 *       each lighting its own patch of the lattice through the shield renderer (the pepper), and jagged arcs from
 *       each flash to the one nearest that fired before it. More, wider and longer-lived for a heavier class.</li>
 *   <li><b>Heavy armour</b>: hard white-blue sparks thrown close along the plating, long fast ricochets glancing
 *       off it, a few dark chips. The fragments mostly bounced.</li>
 *   <li><b>Light plating</b>: softer orange sparks thrown out from the hit, more and bigger chips of torn plating
 *       tumbling away, and a puff of smoke. The fragments tore in.</li>
 * </ul>
 */
public final class FlakImpactPlan {

    /** What was struck. */
    public enum Surface {
        SHIELD,
        HULL_LIGHT,
        HULL_HEAVY
    }

    /**
     * One flash of the pepper, on the face's own tangent plane around the anchor.
     *
     * @param u metres along the face's first tangent
     * @param v metres along the second
     * @param delay ticks after the hit it fires
     * @param size the flash's size, metres
     */
    public record Flash(double u, double v, int delay, double size) {
    }

    /**
     * An arc from one flash to another.
     *
     * @param from the earlier flash's index
     * @param to the later flash's index
     * @param start ticks after the hit it strikes
     * @param life ticks it lives
     * @param seed its jag pattern
     */
    public record Arc(int from, int to, int start, int life, long seed) {
    }

    /**
     * One hull hit's thrown particle, in the hit's own frame: {@code out} along the outward normal, {@code side}
     * and {@code lift} across it.
     *
     * @param out share along the normal
     * @param side share along the first tangent
     * @param lift share along the second
     * @param speed metres per tick
     * @param life ticks
     * @param size metres
     * @param spin degrees per tick, for a tumbling chip
     * @param rgb its colour
     */
    public record Particle(double out, double side, double lift, double speed, int life, double size, double spin,
            int rgb) {
    }

    /**
     * One hit's plan.
     *
     * @param surface what was struck
     * @param grade the firing class
     * @param flashes the shield pepper; empty for a hull
     * @param arcs the arcs between flashes; empty for a hull
     * @param sparks hot sparks
     * @param ricochets long glancing streaks; heavy armour only
     * @param chips tumbling debris
     * @param smoke smoke puffs; light plating only
     * @param flashSize the hit's own core flash, metres
     * @param hotRgb the brightest colour: flash cores and spark heads
     * @param warmRgb the colour hot things cool through
     * @param life ticks until everything is gone
     */
    public record Plan(Surface surface, ComponentGrade grade, List<Flash> flashes, List<Arc> arcs,
            List<Particle> sparks, List<Particle> ricochets, List<Particle> chips, List<Particle> smoke,
            double flashSize, int hotRgb, int warmRgb, int life) {

        public Plan {
            Objects.requireNonNull(surface, "surface");
            Objects.requireNonNull(grade, "grade");
            flashes = List.copyOf(flashes);
            arcs = List.copyOf(arcs);
            sparks = List.copyOf(sparks);
            ricochets = List.copyOf(ricochets);
            chips = List.copyOf(chips);
            smoke = List.copyOf(smoke);
        }

        /**
         * @param age ticks since the hit
         * @return true once nothing is left to draw
         */
        public boolean finished(double age) {
            return age >= life;
        }
    }

    /** Shield flashes at full quality, per class. */
    static final int[] PEPPER = {4, 6, 9, 12, 15};
    /** How far the pepper spreads from the anchor, metres, per class. */
    static final double[] SPREAD = {1.2, 2.0, 3.2, 4.2, 5.2};
    /** Over how many ticks the pepper fires, per class. */
    static final int[] SPREAD_TICKS = {3, 4, 6, 7, 8};
    /** A flash's size, metres, per class. */
    static final double[] FLASH = {0.45, 0.6, 0.85, 1.05, 1.25};
    /** How long a pepper flash glows, ticks. */
    public static final int FLASH_TICKS = 8;

    static final int HEAVY_HOT = 0xF4F8FF;
    static final int HEAVY_WARM = 0x9FC4FF;
    static final int LIGHT_HOT = 0xFFE2A0;
    static final int LIGHT_WARM = 0xFF7A1E;
    static final int CHIP_HEAVY = 0x3A3D44;
    static final int CHIP_LIGHT = 0x5A4A3A;
    static final int SMOKE = 0x4A4744;

    private FlakImpactPlan() {
    }

    /**
     * A shield hit's pepper.
     *
     * @param grade the firing class
     * @param seed the shell's id
     * @param intensity the hit's share of a full shell, 0 to 1
     * @param halfU the face's half extent along its first tangent, metres
     * @param halfV along its second
     * @param quality the viewer's flak quality
     * @param flashReduced whether the viewer asked for fewer flashes: fewer arcs, the same hits
     * @return the plan
     */
    public static Plan shield(ComponentGrade grade, long seed, double intensity, double halfU, double halfV,
            FlakBurstPlan.Quality quality, boolean flashReduced) {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(quality, "quality");
        double strength = unit(intensity);
        int g = grade.sizeRank() - 1;
        SplittableRandom rng = new SplittableRandom(seed * 0x2545F4914F6CDD1DL + 31L * g + 7L);
        int count = Math.max(2, (int) Math.round(PEPPER[g] * (0.6 + 0.4 * strength) * quality.share()));
        double spread = SPREAD[g] * (0.7 + 0.3 * strength);
        double limitU = Math.max(0.2, halfU * 0.92);
        double limitV = Math.max(0.2, halfV * 0.92);
        List<Flash> flashes = new ArrayList<>(count);
        // The first flash is the hit itself, at the anchor, on the hit's own tick.
        flashes.add(new Flash(0.0, 0.0, 0, FLASH[g] * 1.25));
        for (int i = 1; i < count; i++) {
            double r = spread * Math.sqrt(0.15 + 0.85 * rng.nextDouble());
            double a = rng.nextDouble() * Math.PI * 2.0;
            double u = clamp(Math.cos(a) * r, limitU);
            double v = clamp(Math.sin(a) * r, limitV);
            int delay = 1 + rng.nextInt(SPREAD_TICKS[g]);
            flashes.add(new Flash(u, v, delay, FLASH[g] * (0.65 + 0.6 * rng.nextDouble())));
        }
        flashes.sort((x, y) -> Integer.compare(x.delay(), y.delay()));
        List<Arc> arcs = new ArrayList<>();
        int arcStride = flashReduced || quality == FlakBurstPlan.Quality.LOW ? 2 : 1;
        for (int i = 1; i < flashes.size(); i += arcStride) {
            int nearest = nearestEarlier(flashes, i);
            Flash to = flashes.get(i);
            arcs.add(new Arc(nearest, i, to.delay(), 3 + rng.nextInt(2 + g), rng.nextLong()));
        }
        int last = flashes.get(flashes.size() - 1).delay();
        return new Plan(Surface.SHIELD, grade, flashes, arcs, List.of(), List.of(), List.of(), List.of(),
                FLASH[g] * 1.6, 0xF2FBFF, 0x7FD8FF, last + FLASH_TICKS + 2);
    }

    /**
     * A hull hit's sparks, ricochets, debris and smoke.
     *
     * @param heavy true when the plating's armour spent most of the hit
     * @param grade the firing class
     * @param seed the shell's id
     * @param intensity the hit's share of a full shell, 0 to 1
     * @param quality the viewer's flak quality
     * @return the plan
     */
    public static Plan hull(boolean heavy, ComponentGrade grade, long seed, double intensity,
            FlakBurstPlan.Quality quality) {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(quality, "quality");
        double strength = 0.5 + 0.5 * unit(intensity);
        int g = grade.sizeRank() - 1;
        double scale = 1.0 + 0.45 * g;
        SplittableRandom rng = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + (heavy ? 101L : 202L) + g);
        double share = quality.share() * strength;
        List<Particle> sparks = new ArrayList<>();
        List<Particle> ricochets = new ArrayList<>();
        List<Particle> chips = new ArrayList<>();
        List<Particle> smoke = new ArrayList<>();
        if (heavy) {
            // Hard, bright and low along the plate: the fragments skidded off it.
            for (int i = 0, n = count(18 + 8 * g, share, 6); i < n; i++) {
                double a = rng.nextDouble() * Math.PI * 2.0;
                double out = 0.15 + 0.45 * rng.nextDouble();
                double across = Math.sqrt(Math.max(0.0, 1.0 - out * out));
                sparks.add(new Particle(out, Math.cos(a) * across, Math.sin(a) * across,
                        (0.5 + 0.6 * rng.nextDouble()) * scale, 5 + rng.nextInt(6), 0.09 * scale, 0.0, HEAVY_HOT));
            }
            for (int i = 0, n = count(4 + 2 * g, share, 2); i < n; i++) {
                double a = rng.nextDouble() * Math.PI * 2.0;
                double out = 0.2 + 0.25 * rng.nextDouble();
                double across = Math.sqrt(1.0 - out * out);
                ricochets.add(new Particle(out, Math.cos(a) * across, Math.sin(a) * across,
                        (1.1 + 0.7 * rng.nextDouble()) * scale, 6 + rng.nextInt(4), 0.11 * scale, 0.0, HEAVY_WARM));
            }
            for (int i = 0, n = count(3 + g, share, 1); i < n; i++) {
                chips.add(chip(rng, 0.12 * scale, 0.10 + 0.08 * rng.nextDouble(), CHIP_HEAVY));
            }
        } else {
            // Softer, warmer, out of the hole: the fragments tore the plating.
            for (int i = 0, n = count(14 + 6 * g, share, 5); i < n; i++) {
                double[] d = cone(rng, 0.45);
                sparks.add(new Particle(d[0], d[1], d[2], (0.3 + 0.45 * rng.nextDouble()) * scale,
                        7 + rng.nextInt(8), 0.12 * scale, 0.0, LIGHT_HOT));
            }
            for (int i = 0, n = count(9 + 4 * g, share, 3); i < n; i++) {
                chips.add(chip(rng, 0.18 * scale, 0.12 + 0.12 * rng.nextDouble(), CHIP_LIGHT));
            }
            for (int i = 0, n = count(3 + g, share, 2); i < n; i++) {
                double[] d = cone(rng, 0.6);
                smoke.add(new Particle(d[0], d[1], d[2], 0.04 + 0.04 * rng.nextDouble(), 26 + rng.nextInt(16),
                        (1.0 + 0.7 * rng.nextDouble()) * scale, 0.0, SMOKE));
            }
        }
        int life = 0;
        for (List<Particle> layer : List.of(sparks, ricochets, chips, smoke)) {
            for (Particle p : layer) {
                life = Math.max(life, p.life());
            }
        }
        return new Plan(heavy ? Surface.HULL_HEAVY : Surface.HULL_LIGHT, grade, List.of(), List.of(), sparks,
                ricochets, chips, smoke, (heavy ? 1.0 : 1.3) * scale, heavy ? HEAVY_HOT : LIGHT_HOT,
                heavy ? HEAVY_WARM : LIGHT_WARM, Math.max(life, 6));
    }

    /**
     * How bright a pepper flash is at an age.
     *
     * @param flash the flash
     * @param age ticks since the hit
     * @return 0 to 1
     */
    public static double flashAlpha(Flash flash, double age) {
        double t = age - flash.delay();
        if (t < 0.0 || t >= FLASH_TICKS) {
            return 0.0;
        }
        return t < 1.0 ? t : Math.pow(1.0 - (t - 1.0) / (FLASH_TICKS - 1.0), 1.6);
    }

    /**
     * How bright an arc is at an age: it strikes at full and flickers out.
     *
     * @param arc the arc
     * @param age ticks since the hit
     * @return 0 to 1
     */
    public static double arcAlpha(Arc arc, double age) {
        double t = age - arc.start();
        if (t < 0.0 || t >= arc.life()) {
            return 0.0;
        }
        double fade = 1.0 - t / arc.life();
        double flicker = ((long) Math.floor(t * 2.0) + arc.seed()) % 3 == 0 ? 0.55 : 1.0;
        return fade * flicker;
    }

    /**
     * The jag points of an arc between two points on the face, in the face's (u, v, out) frame: a few kinks,
     * lifted off the field so it reads above the lattice.
     *
     * @param arc the arc
     * @param from its start flash
     * @param to its end flash
     * @param age ticks since the hit: the jags re-strike every tick
     * @return u, v, out triples, from start to end
     */
    public static double[][] arcPath(Arc arc, Flash from, Flash to, double age) {
        SplittableRandom rng = new SplittableRandom(arc.seed() + (long) Math.floor(age));
        int kinks = 5;
        double du = to.u() - from.u();
        double dv = to.v() - from.v();
        double length = Math.hypot(du, dv);
        double nu = length > 1e-9 ? -dv / length : 0.0;
        double nv = length > 1e-9 ? du / length : 0.0;
        double[][] out = new double[kinks + 2][];
        for (int i = 0; i <= kinks + 1; i++) {
            double t = i / (double) (kinks + 1);
            double jag = (i == 0 || i == kinks + 1) ? 0.0 : (rng.nextDouble() - 0.5) * length * 0.35;
            out[i] = new double[] {from.u() + du * t + nu * jag, from.v() + dv * t + nv * jag,
                0.08 + 0.12 * Math.sin(Math.PI * t)};
        }
        return out;
    }

    private static int nearestEarlier(List<Flash> flashes, int index) {
        Flash at = flashes.get(index);
        int best = 0;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < index; i++) {
            Flash other = flashes.get(i);
            double d = Math.hypot(other.u() - at.u(), other.v() - at.v());
            if (d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }

    private static Particle chip(SplittableRandom rng, double size, double speed, int rgb) {
        double[] d = cone(rng, 0.7);
        return new Particle(d[0], d[1], d[2], speed, 18 + rng.nextInt(14), size * (0.6 + 0.8 * rng.nextDouble()),
                8 + 24 * rng.nextDouble(), rgb);
    }

    /** A unit direction within a cone about the normal: {@code out} at least {@code minimumOut}. */
    private static double[] cone(SplittableRandom rng, double minimumOut) {
        double out = minimumOut + (1.0 - minimumOut) * rng.nextDouble();
        double across = Math.sqrt(Math.max(0.0, 1.0 - out * out));
        double a = rng.nextDouble() * Math.PI * 2.0;
        return new double[] {out, Math.cos(a) * across, Math.sin(a) * across};
    }

    private static int count(int full, double share, int minimum) {
        return Math.max(Math.min(full, minimum), (int) Math.round(full * share));
    }

    private static double clamp(double value, double limit) {
        return Math.max(-limit, Math.min(limit, value));
    }

    private static double unit(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
