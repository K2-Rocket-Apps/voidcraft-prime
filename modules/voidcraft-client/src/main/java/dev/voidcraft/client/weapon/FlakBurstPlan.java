package dev.voidcraft.client.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.weapon.FlakTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.SplittableRandom;

/**
 * The choreography of one flak burst on screen (Issue #716). It is planned once, from the class, a seed
 * and the graphics quality, and then sampled at any age. Pure arithmetic with no Minecraft type, so it can
 * be tested without a client, and the same burst seen from two clients is the same burst.
 *
 * <p>The burst is built in layers, all scaled from the class's real burst radius:
 * <ol>
 *   <li>a core flash;</li>
 *   <li>an irregular expansion of offset fireball lumps cooling from white through the class's fire colour;</li>
 *   <li>a seeded 3D fragment starburst of streaks that slow under drag;</li>
 *   <li>secondary micro-bursts, delayed and scattered;</li>
 *   <li>a shock ring (two on a capital) in a seeded plane;</li>
 *   <li>aftermath debris chips that tumble and drift;</li>
 *   <li>embers that flicker out;</li>
 *   <li>a lingering haze.</li>
 * </ol>
 *
 * <p>Quality sets how many elements are planned. {@link Lod} thins them by distance at draw time, so a
 * burst far away costs a handful of quads.
 */
public final class FlakBurstPlan {

    /** Graphics quality, from the player's preset. */
    public enum Quality {
        LOW(0.35),
        MEDIUM(0.65),
        HIGH(1.0);

        private final double share;

        Quality(double share) {
            this.share = share;
        }

        /** @return the share of each layer's full count this quality plans */
        public double share() {
            return share;
        }

        /**
         * The quality a preset's impact-sequence budget stands for: 8 or fewer is low, 16 or fewer medium.
         *
         * @param impactSequences the preset's concurrent impact sequences
         * @return the quality
         */
        public static Quality fromImpactSequences(int impactSequences) {
            return impactSequences <= 8 ? LOW : impactSequences <= 16 ? MEDIUM : HIGH;
        }

        /** @return how many bursts may play at once */
        public int maxBursts() {
            return switch (this) {
                case LOW -> 8;
                case MEDIUM -> 16;
                case HIGH -> 24;
            };
        }
    }

    /** Distance detail. */
    public enum Lod {
        NEAR,
        MID,
        FAR;

        /** Inside this, every planned element is drawn. */
        public static final double NEAR_METRES = 48.0;

        /** Inside this, half; beyond it, the bright layers only. */
        public static final double MID_METRES = 160.0;

        /**
         * @param metres the burst's distance from the camera
         * @return the detail it is drawn at
         */
        public static Lod of(double metres) {
            return metres < NEAR_METRES ? NEAR : metres < MID_METRES ? MID : FAR;
        }

        /** @return draw every n-th fragment */
        public int fragmentStride() {
            return switch (this) {
                case NEAR -> 1;
                case MID -> 2;
                case FAR -> 4;
            };
        }

        /** @return draw every n-th fireball lump */
        public int lumpStride() {
            return this == FAR ? 2 : 1;
        }

        /** @return whether embers, debris chips and micro-burst sparks are drawn */
        public boolean drawsSmallDetail() {
            return this == NEAR;
        }

        /** @return whether micro-bursts are drawn at all */
        public boolean drawsMicroBursts() {
            return this != FAR;
        }

        /** @return how many haze puffs at most */
        public int maxPuffs() {
            return switch (this) {
                case NEAR -> Integer.MAX_VALUE;
                case MID -> 3;
                case FAR -> 1;
            };
        }
    }

    /**
     * The class's colours, 0xRRGGBB.
     *
     * @param core the core flash
     * @param hot the first instant of the fireball and the fragments' heads
     * @param fire the fireball as it cools
     * @param ember fragment tails, embers and the ring
     * @param smoke the haze
     */
    public record Palette(int core, int hot, int fire, int ember, int smoke) {
    }

    /**
     * A point element: a fireball lump, a micro-burst or a haze puff.
     *
     * @param x offset from the centre, metres
     * @param y offset
     * @param z offset
     * @param size its size, metres
     * @param delay ticks before it appears
     * @param life ticks it lasts once it has appeared
     */
    public record Point(double x, double y, double z, double size, int delay, int life) {
    }

    /**
     * A moving element: a fragment streak, an ember or a debris chip.
     *
     * @param dx unit direction
     * @param dy unit direction
     * @param dz unit direction
     * @param speed initial speed, metres per tick
     * @param drag fraction of speed lost per tick, as an exponential rate
     * @param life ticks
     * @param size width (streaks, embers) or edge (chips), metres
     * @param spin degrees per tick a chip turns, or a flicker phase for an ember
     */
    public record Mover(double dx, double dy, double dz, double speed, double drag, int life, double size,
            double spin) {

        /**
         * @param age ticks since launch
         * @return distance travelled, metres
         */
        public double distance(double age) {
            if (!(age > 0.0)) {
                return 0.0;
            }
            return drag <= 0.0 ? speed * age : speed * (1.0 - Math.exp(-drag * age)) / drag;
        }
    }

    /**
     * A unit direction: a shock ring's plane normal.
     *
     * @param x x
     * @param y y
     * @param z z
     */
    public record Direction(double x, double y, double z) {
    }

    /**
     * One planned burst.
     *
     * @param grade its class
     * @param quality the quality it was planned at
     * @param radius the class's burst radius, metres
     * @param size the burst's drawn scale, metres: the radius, enlarged most for the smallest class so a light
     *     burst still reads at range
     * @param coreTicks the core flash's life
     * @param expandTicks the fireball's growth
     * @param lifetime ticks until the last haze is gone
     * @param palette its colours
     * @param lumps the fireball lumps
     * @param fragments the starburst
     * @param microBursts the secondary bursts
     * @param rings unit normals of each shock ring's plane
     * @param ringTicks a ring's life
     * @param ringRadius a ring's final radius, metres
     * @param chips debris
     * @param embers embers
     * @param puffs haze
     */
    public record Plan(ComponentGrade grade, Quality quality, double radius, double size, int coreTicks,
            int expandTicks,
            int lifetime, Palette palette, List<Point> lumps, List<Mover> fragments, List<Point> microBursts,
            List<Direction> rings, int ringTicks, double ringRadius, List<Mover> chips, List<Mover> embers,
            List<Point> puffs) {

        public Plan {
            Objects.requireNonNull(grade, "grade");
            lumps = List.copyOf(lumps);
            fragments = List.copyOf(fragments);
            microBursts = List.copyOf(microBursts);
            rings = List.copyOf(rings);
            chips = List.copyOf(chips);
            embers = List.copyOf(embers);
            puffs = List.copyOf(puffs);
        }

        /** @return whether nothing is left to draw at this age */
        public boolean finished(double age) {
            return age >= lifetime;
        }
    }

    /** The most fragments any burst plans: a high-quality capital's, and no more for the two classes above it. */
    public static final int MAX_FRAGMENTS = 72;

    private record Shape(double scale, int coreTicks, int expandTicks, int lifetime, int lumps, int fragments,
            int micro,
            int rings, int ringTicks, double ringFactor, int embers, int puffs, int fragmentLife, Palette palette) {
    }

    private static final Shape LIGHT = new Shape(1.6, 2, 6, 34, 5, 28, 1, 1, 6, 2.0, 12, 3, 9,
            new Palette(0xFFFFF4, 0xFFF2B0, 0xFFC860, 0xFFB040, 0x9A9890));
    private static final Shape STANDARD = new Shape(1.35, 3, 9, 50, 8, 44, 3, 1, 8, 2.3, 20, 5, 13,
            new Palette(0xFFFFF0, 0xFFE08A, 0xFF9A30, 0xFF8A20, 0x77716A));
    private static final Shape CAPITAL = new Shape(1.2, 4, 13, 80, 12, MAX_FRAGMENTS, 6, 2, 11, 2.6, 34, 8, 19,
            new Palette(0xFFF8F0, 0xFFD070, 0xFF6A1A, 0xFF5A10, 0x4E4842));
    /** ADR-0174: more secondary bursts and a third shock ring, its tails and ring in the class's violet. */
    private static final Shape SUPERCAPITAL = new Shape(1.2, 5, 15, 96, 14, MAX_FRAGMENTS, 8, 3, 13, 2.7, 40, 9, 22,
            new Palette(0xFFFAFF, 0xFFD8A0, 0xFF5418, 0xC070FF, 0x443E48));
    /** ADR-0174: the biggest burst: it hangs longest, and its tails and rings are the class's cyan. */
    private static final Shape STRATEGIC = new Shape(1.2, 6, 18, 116, 17, MAX_FRAGMENTS, 11, 4, 15, 2.8, 48, 11, 26,
            new Palette(0xF4FFFF, 0xFFE8C0, 0xFF4410, 0x58DCFF, 0x34393E));

    private FlakBurstPlan() {
    }

    /**
     * Plans one burst.
     *
     * @param grade the class
     * @param seed the shell's identity, so every client draws the same burst
     * @param quality the graphics quality
     * @return the plan
     */
    public static Plan plan(ComponentGrade grade, long seed, Quality quality) {
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(quality, "quality");
        Shape shape = switch (grade) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
        FlakTuning tuning = FlakTuning.of(grade);
        double radius = tuning.burstRadiusCells() * shape.scale();
        SplittableRandom rng = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + grade.ordinal());
        double share = quality.share();

        List<Point> lumps = new ArrayList<>();
        for (int i = 0, n = count(shape.lumps(), share, 3); i < n; i++) {
            double[] u = unit(rng);
            double reach = radius * 0.5 * Math.sqrt(rng.nextDouble());
            lumps.add(new Point(u[0] * reach, u[1] * reach, u[2] * reach, radius * (0.8 + 0.5 * rng.nextDouble()),
                    i == 0 ? 0 : rng.nextInt(3),
                    (int) Math.round(shape.expandTicks() * (1.4 + 0.4 * rng.nextDouble()))));
        }
        List<Mover> fragments = new ArrayList<>();
        for (int i = 0, n = count(shape.fragments(), share, 8); i < n; i++) {
            double[] u = unit(rng);
            // A third of the starburst are long fast primary streaks; the rest slower and shorter.
            boolean primary = i % 3 == 0;
            double speed = radius * (primary ? 0.75 + 0.35 * rng.nextDouble() : 0.3 + 0.35 * rng.nextDouble());
            int life = (int) Math.round(shape.fragmentLife() * (primary ? 1.0 : 0.6 + 0.3 * rng.nextDouble()));
            double width = radius * (primary ? 0.05 : 0.035) * (0.8 + 0.4 * rng.nextDouble());
            fragments.add(new Mover(u[0], u[1], u[2], speed, 0.16 + 0.06 * rng.nextDouble(), Math.max(4, life),
                    width, primary ? 1.0 : 0.0));
        }
        List<Point> micro = new ArrayList<>();
        int microCount = quality == Quality.LOW ? Math.min(1, shape.micro()) : count(shape.micro(), share, 1);
        for (int i = 0; i < microCount; i++) {
            double[] u = unit(rng);
            double reach = radius * (0.55 + 0.55 * rng.nextDouble());
            micro.add(new Point(u[0] * reach, u[1] * reach, u[2] * reach, radius * (0.22 + 0.18 * rng.nextDouble()),
                    2 + rng.nextInt(3 + 3 * (grade.sizeRank() - 1)), 4 + rng.nextInt(3)));
        }
        List<Direction> rings = new ArrayList<>();
        for (int i = 0; i < shape.rings(); i++) {
            double[] u = unit(rng);
            rings.add(new Direction(u[0], u[1], u[2]));
        }
        List<Mover> chips = new ArrayList<>();
        int chipCount = quality == Quality.LOW ? 0 : count(tuning.visualFragments(), share, 1);
        for (int i = 0; i < chipCount; i++) {
            double[] u = unit(rng);
            chips.add(new Mover(u[0], u[1], u[2], radius * (0.04 + 0.05 * rng.nextDouble()), 0.01,
                    (int) Math.round(shape.lifetime() * (0.6 + 0.4 * rng.nextDouble())),
                    0.06 + 0.04 * (grade.sizeRank() - 1) + 0.06 * rng.nextDouble(), 8.0 + 30.0 * rng.nextDouble()));
        }
        List<Mover> embers = new ArrayList<>();
        for (int i = 0, n = count(shape.embers(), share, 3); i < n; i++) {
            double[] u = unit(rng);
            embers.add(new Mover(u[0], u[1], u[2], radius * (0.06 + 0.16 * rng.nextDouble()), 0.07,
                    (int) Math.round(15 + (shape.lifetime() * 0.75 - 15) * rng.nextDouble()),
                    0.05 + 0.025 * (grade.sizeRank() - 1) + 0.05 * rng.nextDouble(), rng.nextDouble() * Math.PI * 2));
        }
        List<Point> puffs = new ArrayList<>();
        for (int i = 0, n = count(shape.puffs(), share, 1); i < n; i++) {
            double[] u = unit(rng);
            double reach = radius * 0.55 * Math.sqrt(rng.nextDouble());
            // The haze gathers as the fireball cools, not under the flash.
            int delay = (int) Math.round(shape.expandTicks() * 0.6) + rng.nextInt(4);
            puffs.add(new Point(u[0] * reach, u[1] * reach, u[2] * reach, radius * (1.0 + 0.5 * rng.nextDouble()),
                    delay, (int) Math.round((shape.lifetime() - delay) * (0.7 + 0.3 * rng.nextDouble()))));
        }
        return new Plan(grade, quality, tuning.burstRadiusCells(), radius, shape.coreTicks(), shape.expandTicks(),
                shape.lifetime(),
                shape.palette(), lumps, fragments, micro, rings, shape.ringTicks(), radius * shape.ringFactor(),
                chips, embers, puffs);
    }

    // --- sampling ---------------------------------------------------------------------------------------

    /** @return the core flash's opacity at an age, 0 once it is over */
    public static double coreAlpha(Plan plan, double age) {
        if (age < 0.0 || age >= plan.coreTicks()) {
            return 0.0;
        }
        double t = age / plan.coreTicks();
        return 1.0 - t * t;
    }

    /** @return the core flash's size, metres */
    public static double coreSize(Plan plan, double age) {
        return plan.size() * (1.4 + 0.8 * Math.min(1.0, Math.max(0.0, age) / plan.coreTicks()));
    }

    /**
     * How far through its life a delayed element is.
     *
     * @return 0 to 1 while it shows, negative before, above 1 after
     */
    public static double progress(Point point, double age) {
        return (age - point.delay()) / Math.max(1, point.life());
    }

    /** @return the fireball's overall glow size at an age, metres */
    public static double fireballSize(Plan plan, double age) {
        double p = Math.min(1.0, Math.max(0.0, age / plan.expandTicks()));
        return plan.size() * (1.0 + 1.4 * (1.0 - Math.pow(1.0 - p, 2.5)));
    }

    /** @return the fireball's overall glow opacity at an age */
    public static double fireballAlpha(Plan plan, double age) {
        double end = plan.expandTicks() * 1.6;
        if (age < 0.0 || age >= end) {
            return 0.0;
        }
        return Math.pow(1.0 - age / end, 1.8);
    }

    /** @return a fireball lump's size at its progress */
    public static double lumpSize(Plan plan, Point lump, double p) {
        double grow = 1.0 - Math.pow(1.0 - Math.min(1.0, Math.max(0.0, p * 1.5)), 3.0);
        return lump.size() * (0.35 + 1.15 * grow);
    }

    /** @return a fireball lump's opacity at its progress */
    public static double lumpAlpha(double p) {
        if (p < 0.0 || p >= 1.0) {
            return 0.0;
        }
        return Math.pow(1.0 - p, 1.4);
    }

    /**
     * The fireball's colour as it cools: core, hot, fire, then toward smoke.
     *
     * @return 0xRRGGBB
     */
    public static int lumpColour(Plan plan, double p) {
        Palette c = plan.palette();
        if (p < 0.15) {
            return mix(c.core(), c.hot(), p / 0.15);
        }
        if (p < 0.5) {
            return mix(c.hot(), c.fire(), (p - 0.15) / 0.35);
        }
        return mix(c.fire(), c.smoke(), Math.min(1.0, (p - 0.5) / 0.5) * 0.7);
    }

    /** @return a moving element's opacity at an age */
    public static double moverAlpha(Mover mover, double age) {
        if (age < 0.0 || age >= mover.life()) {
            return 0.0;
        }
        return Math.pow(1.0 - age / mover.life(), 1.2);
    }

    /** @return an ember's opacity, flickering */
    public static double emberAlpha(Mover ember, double age, boolean steady) {
        double base = moverAlpha(ember, age);
        return steady ? base : base * (0.6 + 0.4 * Math.sin(ember.spin() + age * 0.9));
    }

    /** @return a shock ring's radius at an age, metres */
    public static double ringRadius(Plan plan, double age) {
        double p = Math.min(1.0, Math.max(0.0, age / plan.ringTicks()));
        return plan.ringRadius() * (0.15 + 0.85 * (1.0 - Math.pow(1.0 - p, 2.2)));
    }

    /** @return a shock ring's opacity at an age */
    public static double ringAlpha(Plan plan, double age) {
        if (age < 0.0 || age >= plan.ringTicks()) {
            return 0.0;
        }
        return Math.pow(1.0 - age / plan.ringTicks(), 1.6);
    }

    /** @return a haze puff's size at its progress */
    public static double puffSize(Point puff, double p) {
        return puff.size() * (0.6 + 1.0 * (1.0 - Math.exp(-Math.max(0.0, p) * 3.0)));
    }

    /** @return a haze puff's opacity at its progress */
    public static double puffAlpha(double p) {
        if (p < 0.0 || p >= 1.0) {
            return 0.0;
        }
        double in = Math.min(1.0, p / 0.08);
        return 0.32 * in * Math.pow(1.0 - p, 1.3);
    }

    /** @return a micro-burst's opacity at its progress */
    public static double microAlpha(double p) {
        if (p < 0.0 || p >= 1.0) {
            return 0.0;
        }
        return 1.0 - p * p;
    }

    /**
     * The smallest a bright element is drawn at a distance, so a far burst still reads as a burst and not
     * a single pixel.
     *
     * @param size the planned size, metres
     * @param metres the distance from the camera
     * @return the drawn size
     */
    public static double visibleSize(double size, double metres) {
        return Math.max(size, metres * 0.03);
    }

    /** Mixes two colours. */
    public static int mix(int from, int to, double t) {
        double k = Math.max(0.0, Math.min(1.0, t));
        int r = (int) Math.round(((from >> 16) & 0xFF) * (1 - k) + ((to >> 16) & 0xFF) * k);
        int g = (int) Math.round(((from >> 8) & 0xFF) * (1 - k) + ((to >> 8) & 0xFF) * k);
        int b = (int) Math.round((from & 0xFF) * (1 - k) + (to & 0xFF) * k);
        return (r << 16) | (g << 8) | b;
    }

    private static int count(int full, double share, int minimum) {
        if (full <= 0) {
            return 0;
        }
        return Math.max(Math.min(full, minimum), (int) Math.round(full * share));
    }

    private static double[] unit(SplittableRandom rng) {
        double z = rng.nextDouble() * 2.0 - 1.0;
        double a = rng.nextDouble() * Math.PI * 2.0;
        double r = Math.sqrt(1.0 - z * z);
        return new double[] {r * Math.cos(a), r * Math.sin(a), z};
    }
}
