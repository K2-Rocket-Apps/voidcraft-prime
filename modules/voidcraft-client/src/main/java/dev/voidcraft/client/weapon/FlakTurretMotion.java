package dev.voidcraft.client.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * How a flak cannon's turret moves on screen (Issue #716): servo traverse and elevation limits, the
 * idle scan, the class's recoil, the barrel heat after a shot and the capacitor glow. Pure arithmetic
 * on angles and tick counts, so it is the same in the player's view and in a viewscreen's nested pass,
 * and it decides nothing about the shot: where a shell went is the server's, and the turret is only
 * turned to agree with it.
 *
 * <p>Angles are in the turret's own frame: its up axis is the block's facing (the centre of its arc),
 * yaw turns about that axis and elevation is measured up from the mounting plane, so 90 degrees is
 * straight along the facing. The lowest elevation is {@code 90 - arc}, the class's arc tolerance.
 */
public final class FlakTurretMotion {

    /**
     * One class's motion.
     *
     * @param grade the class
     * @param barrels how many barrels it draws
     * @param traverseDegreesPerTick fastest yaw slew
     * @param elevateDegreesPerTick fastest elevation slew
     * @param minElevationDegrees the lowest the barrels go, {@code 90 - arc}
     * @param recoilPixels how far a barrel slides back on a shot, in sixteenths of a block
     * @param recoilBackTicks ticks to full recoil
     * @param recoilReturnTicks ticks back to battery
     * @param housingKickPixels how far the whole housing rocks back on a shot
     * @param idleSweepDegrees half-width of the idle scan
     * @param idlePeriodTicks one idle scan cycle
     * @param idleElevationDegrees the idle scan's elevation
     */
    public record Spec(
            ComponentGrade grade,
            int barrels,
            double traverseDegreesPerTick,
            double elevateDegreesPerTick,
            double minElevationDegrees,
            double recoilPixels,
            int recoilBackTicks,
            int recoilReturnTicks,
            double housingKickPixels,
            double idleSweepDegrees,
            int idlePeriodTicks,
            double idleElevationDegrees) {

        public Spec {
            Objects.requireNonNull(grade, "grade");
            if (barrels < 1 || recoilBackTicks < 1 || recoilReturnTicks < 1 || idlePeriodTicks < 1) {
                throw new IllegalArgumentException("a turret needs a barrel and positive timings");
            }
        }
    }

    /** How long a barrel glows after its shot, ticks. */
    public static final int HEAT_TICKS = 30;

    /** How long a status report keeps the turret tracking before it falls back to its idle scan. */
    public static final int TRACK_STALE_TICKS = 60;

    private static final Spec LIGHT = new Spec(ComponentGrade.LIGHT, 1, 12.0, 10.0, 20.0, 2.0, 1, 5, 0.0,
            35.0, 120, 40.0);
    private static final Spec STANDARD = new Spec(ComponentGrade.STANDARD, 2, 8.0, 7.0, 30.0, 2.75, 2, 7, 0.4,
            30.0, 160, 38.0);
    private static final Spec CAPITAL = new Spec(ComponentGrade.CAPITAL, 3, 5.0, 4.0, 35.0, 3.75, 2, 11, 0.9,
            25.0, 220, 35.0);
    /** ADR-0174: four barrels on a heavier, slower mount whose 50-degree arc stops them at 40 degrees. */
    private static final Spec SUPERCAPITAL = new Spec(ComponentGrade.SUPERCAPITAL, 4, 4.0, 3.2, 40.0, 4.25, 3, 13,
            1.1, 22.0, 260, 33.0);
    /** ADR-0174: five barrels, the slowest mount, a 45-degree arc. */
    private static final Spec STRATEGIC = new Spec(ComponentGrade.STRATEGIC, 5, 3.2, 2.6, 45.0, 4.75, 3, 15, 1.3,
            20.0, 300, 32.0);

    private FlakTurretMotion() {
    }

    /**
     * @param grade the cannon's class
     * @return its motion
     */
    public static Spec spec(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL -> SUPERCAPITAL;
            case STRATEGIC -> STRATEGIC;
        };
    }

    /**
     * Yaw and elevation of a direction in the turret's frame, the elevation held inside the arc.
     *
     * @param x across the mounting plane
     * @param y along the facing
     * @param z across the mounting plane, the yaw-zero axis
     * @param spec the class
     * @return {yaw, elevation} in degrees; {0, 90} for a zero vector
     */
    public static double[] aim(double x, double y, double z, Spec spec) {
        double length = Math.sqrt(x * x + y * y + z * z);
        if (!(length > 1e-9) || !Double.isFinite(length)) {
            return new double[] {0.0, 90.0};
        }
        double elevation = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, y / length))));
        double yaw = Math.hypot(x, z) < 1e-9 ? 0.0 : Math.toDegrees(Math.atan2(x, z));
        return new double[] {yaw, clamp(elevation, spec.minElevationDegrees(), 90.0)};
    }

    /**
     * Turns a ship-local direction into a turret's frame, its up axis on the block's facing.
     *
     * <p>The renderer turns the turret the other way: up onto the facing by a quarter or half turn
     * about X (north, south, down) or Z (east, west), so the two always agree.
     *
     * @param facing the block's facing, Minecraft's 3D data value (down 0, up 1, north 2, south 3, west 4,
     *     east 5)
     * @param x ship-local x
     * @param y ship-local y
     * @param z ship-local z
     * @return {x, y, z} in the turret's frame
     */
    public static double[] toTurretFrame(int facing, double x, double y, double z) {
        return switch (facing) {
            case 0 -> new double[] {x, -y, -z};
            case 2 -> new double[] {x, -z, y};
            case 3 -> new double[] {x, z, -y};
            case 4 -> new double[] {y, -x, z};
            case 5 -> new double[] {-y, x, z};
            default -> new double[] {x, y, z};
        };
    }

    /** The idle scan's yaw at a moment: a slow sweep about a per-turret heading. */
    public static double idleYaw(double time, long seed, Spec spec, boolean reducedMotion) {
        double centre = Math.floorMod(seed * 2654435761L, 360L);
        if (reducedMotion) {
            return wrap(centre);
        }
        double phase = 2.0 * Math.PI * (time + Math.floorMod(seed, spec.idlePeriodTicks())) / spec.idlePeriodTicks();
        return wrap(centre + spec.idleSweepDegrees() * Math.sin(phase));
    }

    /** The idle scan's elevation at a moment: a gentle nod about the class's idle elevation. */
    public static double idleElevation(double time, long seed, Spec spec, boolean reducedMotion) {
        if (reducedMotion) {
            return spec.idleElevationDegrees();
        }
        double phase = 2.0 * Math.PI * (time + Math.floorMod(seed, 97L)) / (spec.idlePeriodTicks() * 0.7);
        return clamp(spec.idleElevationDegrees() + 4.0 * Math.sin(phase), spec.minElevationDegrees(), 90.0);
    }

    /**
     * How far a barrel sits back from battery after its shot: a fast kick, then an eased return.
     *
     * @param ticksSinceShot ticks since the shot, partial tick included; negative or NaN for never
     * @param spec the class
     * @return sixteenths of a block, 0 at battery
     */
    public static double recoil(double ticksSinceShot, Spec spec) {
        if (!(ticksSinceShot >= 0.0)) {
            return 0.0;
        }
        double back = spec.recoilBackTicks();
        if (ticksSinceShot <= back) {
            double t = ticksSinceShot / back;
            return spec.recoilPixels() * (1.0 - (1.0 - t) * (1.0 - t));
        }
        double t = (ticksSinceShot - back) / spec.recoilReturnTicks();
        if (t >= 1.0) {
            return 0.0;
        }
        double eased = t * t * (3.0 - 2.0 * t);
        return spec.recoilPixels() * (1.0 - eased);
    }

    /** How far the housing rocks back: the barrels' curve scaled to the class's housing kick. */
    public static double housingKick(double ticksSinceShot, Spec spec) {
        return spec.recoilPixels() <= 0.0 ? 0.0
                : recoil(ticksSinceShot, spec) / spec.recoilPixels() * spec.housingKickPixels();
    }

    /**
     * A barrel's glow after its shot, fading over {@link #HEAT_TICKS}.
     *
     * @param ticksSinceShot ticks since the shot; negative or NaN for never
     * @return 0 to 1
     */
    public static double heat(double ticksSinceShot) {
        if (!(ticksSinceShot >= 0.0) || ticksSinceShot >= HEAT_TICKS) {
            return 0.0;
        }
        double t = 1.0 - ticksSinceShot / HEAT_TICKS;
        return t * t;
    }

    /**
     * The capacitor glow: rising with charge, with a slow breathing pulse once full (none under reduced
     * motion or reduced flashing).
     *
     * @param charge 0 to 1
     * @param time ticks, partial included
     * @param steady whether to hold the glow steady
     * @return 0 to 1
     */
    public static double chargeGlow(double charge, double time, boolean steady) {
        double c = clamp(Double.isFinite(charge) ? charge : 0.0, 0.0, 1.0);
        double glow = 0.15 + 0.85 * Math.pow(c, 1.5);
        if (c >= 0.999 && !steady) {
            glow *= 0.85 + 0.15 * (0.5 + 0.5 * Math.sin(time * 2.0 * Math.PI / 40.0));
        }
        return clamp(glow, 0.0, 1.0);
    }

    /**
     * Which barrel a shot leaves from: a Barrage shell from its own barrel, a single shot from the
     * next in turn.
     *
     * @param barrageIndex the shell's place in a Barrage, or negative for a single shot
     * @param next the turret's next barrel in turn
     * @param spec the class
     * @return the barrel index
     */
    public static int barrelFor(int barrageIndex, int next, Spec spec) {
        int index = barrageIndex >= 0 ? barrageIndex : next;
        return Math.floorMod(index, spec.barrels());
    }

    /**
     * A turret's servo: its current yaw and elevation, slewed toward a target at the class's rates,
     * with the previous tick's angles kept for partial-tick interpolation. Stepped once per client
     * tick and only ever read by the renderer, so a nested render pass cannot advance it twice.
     */
    public static final class Servo {
        private double yaw;
        private double elevation;
        private double previousYaw;
        private double previousElevation;
        private boolean placed;

        /** Steps one tick toward a target. The first step snaps onto it. */
        public void step(double targetYaw, double targetElevation, Spec spec) {
            previousYaw = yaw;
            previousElevation = elevation;
            if (!placed) {
                snap(targetYaw, targetElevation);
                return;
            }
            double turn = clamp(shortest(yaw, targetYaw), -spec.traverseDegreesPerTick(),
                    spec.traverseDegreesPerTick());
            yaw = wrap(yaw + turn);
            double lift = clamp(targetElevation - elevation, -spec.elevateDegreesPerTick(),
                    spec.elevateDegreesPerTick());
            elevation = clamp(elevation + lift, spec.minElevationDegrees(), 90.0);
        }

        /** Puts the servo on an angle at once, previous tick included: a shot the server reports. */
        public void snap(double targetYaw, double targetElevation) {
            yaw = wrap(targetYaw);
            elevation = targetElevation;
            previousYaw = yaw;
            previousElevation = elevation;
            placed = true;
        }

        /** @return whether the servo has been stepped or snapped at least once */
        public boolean placed() {
            return placed;
        }

        /**
         * How far the mount turned in its last step, yaw and elevation together.
         *
         * @return degrees turned in the last tick; zero for a mount at rest or one that was just placed
         */
        public double lastStepDegrees() {
            return Math.hypot(shortest(previousYaw, yaw), elevation - previousElevation);
        }

        /** @return the yaw between the last two steps, degrees */
        public double yaw(double partialTick) {
            return wrap(previousYaw + shortest(previousYaw, yaw) * clamp(partialTick, 0.0, 1.0));
        }

        /** @return the elevation between the last two steps, degrees */
        public double elevation(double partialTick) {
            return previousElevation + (elevation - previousElevation) * clamp(partialTick, 0.0, 1.0);
        }
    }

    /** The signed shortest turn from one yaw to another, degrees in (-180, 180]. */
    static double shortest(double from, double to) {
        double delta = Math.floorMod((long) Math.floor((to - from) * 1_000_000.0), 360_000_000L) / 1_000_000.0;
        return delta > 180.0 ? delta - 360.0 : delta;
    }

    static double wrap(double degrees) {
        double wrapped = degrees % 360.0;
        return wrapped < 0.0 ? wrapped + 360.0 : wrapped;
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }
}
