package dev.voidcraft.client.transporter;

/**
 * How a transporter core, pad, emitter and pattern buffer animate (plan sections 5.2 to 5.5, ADR-0152 Amendment 17),
 * from the part's replicated motion and the level's game time alone, so every client draws the same thing and none
 * decides it. Pure: the block-entity renderer only draws what this says.
 */
public final class TransporterEquipmentAnimation {

    /** The petals round a pad's lens. */
    public static final int PETALS = 6;

    /** The vanes round an emitter's lens. */
    public static final int VANES = 8;

    /** The motes in a buffer's column. */
    public static final int MOTES = 8;

    /** The petal a damaged pad has dark (plan section 5.3: "one petal dark"). */
    public static final int DARK_PETAL = 2;

    /** How a part moves, as the server wrote it: the {@code motion} block state's values, in order. */
    public enum Motion {
        IDLE,
        CHARGING,
        BEAMING,
        SETTLING,
        TARGETED,
        OBSTRUCTED,
        SCANNING;

        /**
         * @param name a {@code motion} value's name, any case
         * @return the motion; IDLE for a name this client does not know
         */
        public static Motion named(String name) {
            for (Motion motion : values()) {
                if (motion.name().equalsIgnoreCase(name)) {
                    return motion;
                }
            }
            return IDLE;
        }
    }

    /** The status lens's colour (plan section 5.2). */
    public enum Lens {
        GREEN(0x66FF88),
        AMBER(0xFFB833),
        WHITE_CYAN(0xCCF6FF),
        RED(0xFF4433);

        private final int rgb;

        Lens(int rgb) {
            this.rgb = rgb;
        }

        /** @return its colour, 0xRRGGBB */
        public int rgb() {
            return rgb;
        }
    }

    private TransporterEquipmentAnimation() {
    }

    /**
     * Whether a damaged part's light is out this tick: a deterministic flicker, about one tick in four.
     *
     * @param damaged whether the part is damaged
     * @param time the game time, ticks
     * @param seed the part's own offset (its cell's hash), so neighbours do not flicker together
     * @return whether to draw it dark this tick
     */
    public static boolean flickerOut(boolean damaged, long time, int seed) {
        if (!damaged) {
            return false;
        }
        long mixed = (time + seed) * 0x9E3779B97F4A7C15L;
        return ((mixed >>> 40) & 3) == 0;
    }

    /**
     * One pad petal's brightness (plan section 5.3): a faint outline idle, a clockwise chase when chosen as the
     * destination, fully lit while charging and beaming, fading as it settles, and an amber pulse when obstructed.
     *
     * @param motion the pad's motion
     * @param petal which petal, 0 to {@link #PETALS} - 1, clockwise from the pad's north
     * @param time the game time, ticks, with its fraction
     * @param damaged whether the pad is damaged: one petal stays dark
     * @return 0 to 1
     */
    public static double petal(Motion motion, int petal, double time, boolean damaged) {
        if (damaged && petal == DARK_PETAL) {
            return 0.0;
        }
        return switch (motion) {
            case IDLE -> 0.12;
            case TARGETED -> {
                int lit = (int) Math.floorMod((long) Math.floor(time / 3.0), PETALS);
                if (petal == lit) {
                    yield 1.0;
                }
                yield petal == Math.floorMod(lit - 1, PETALS) ? 0.5 : 0.15;
            }
            case CHARGING, BEAMING -> 1.0;
            case SETTLING, SCANNING -> 0.45;
            case OBSTRUCTED -> 0.3 + 0.7 * pulse(time, 16.0);
        };
    }

    /**
     * @param motion the pad's motion
     * @return whether its petals are amber rather than cyan: only when obstructed
     */
    public static boolean petalsAmber(Motion motion) {
        return motion == Motion.OBSTRUCTED;
    }

    /**
     * The ring a charging or beaming pad sends up (plan section 5.3), as a share of its 1.8 m climb, and its strength.
     *
     * @param motion the pad's motion
     * @param time the game time, ticks, with its fraction
     * @return {rise share 0 to 1, strength 0 to 1}; strength 0 when no ring is drawn
     */
    public static double[] risingRing(Motion motion, double time) {
        if (motion != Motion.CHARGING && motion != Motion.BEAMING) {
            return new double[] {0.0, 0.0};
        }
        double period = motion == Motion.BEAMING ? 12.0 : 30.0;
        double rise = (time % period) / period;
        return new double[] {rise, (1.0 - rise) * (motion == Motion.BEAMING ? 0.9 : 0.5)};
    }

    /**
     * How fast the core's focusing coil turns (plan section 5.2): faster as the capacitor fills, fastest beaming.
     *
     * @param motion the core's motion
     * @param charge its capacitor in quarters, 0 to 4
     * @return turns a second
     */
    public static double coilTurnsPerSecond(Motion motion, int charge) {
        return switch (motion) {
            case CHARGING, SCANNING -> 0.5 + 0.25 * Math.max(0, Math.min(4, charge));
            case BEAMING -> 2.0;
            case SETTLING -> 0.6;
            default -> 0.25;
        };
    }

    /**
     * The core's glass column (plan section 5.2): a 2 s pulse idle, brightening with the capacitor while charging,
     * at its peak to the commit, easing as it settles.
     *
     * @param motion the core's motion
     * @param charge its capacitor in quarters, 0 to 4
     * @param time the game time, ticks, with its fraction
     * @return {fill share 0 to 1, brightness 0 to 1}
     */
    public static double[] column(Motion motion, int charge, double time) {
        return switch (motion) {
            case CHARGING, SCANNING -> new double[] {Math.max(0.1, charge / 4.0), 0.4 + 0.15 * charge};
            case BEAMING -> new double[] {1.0, 1.0};
            case SETTLING -> new double[] {0.6, 0.5};
            default -> new double[] {1.0, 0.18 + 0.12 * pulse(time, 40.0)};
        };
    }

    /**
     * @param motion the core's motion
     * @param damaged whether it is damaged
     * @return its status lens's colour (plan section 5.2)
     */
    public static Lens lens(Motion motion, boolean damaged) {
        if (damaged) {
            return Lens.RED;
        }
        return switch (motion) {
            case CHARGING, SCANNING -> Lens.AMBER;
            case BEAMING, SETTLING -> Lens.WHITE_CYAN;
            default -> Lens.GREEN;
        };
    }

    /**
     * How fast an emitter's vanes turn (plan section 5.4): still idle, turning while charging, fastest beaming.
     *
     * @param motion the emitter's motion
     * @return turns a second
     */
    public static double vaneTurnsPerSecond(Motion motion) {
        return switch (motion) {
            case CHARGING, SCANNING -> 0.5;
            case BEAMING -> 1.5;
            case SETTLING -> 0.35;
            default -> 0.0;
        };
    }

    /**
     * @param motion the emitter's motion
     * @return its vanes' glow, 0 to 1: a dim lens idle
     */
    public static double vaneGlow(Motion motion) {
        return switch (motion) {
            case CHARGING, SCANNING -> 0.6;
            case BEAMING -> 1.0;
            case SETTLING -> 0.4;
            default -> 0.1;
        };
    }

    /**
     * @param motion the emitter's motion
     * @return the bright downward cone under its lens, 0 to 1: only while beaming
     */
    public static double cone(Motion motion) {
        return motion == Motion.BEAMING ? 1.0 : 0.0;
    }

    /**
     * Where one of a buffer's motes is in its column (plan section 5.5): a slow drift idle, streaming upward while the
     * transport dematerializes.
     *
     * @param motion the buffer's motion
     * @param mote which mote, 0 to {@link #MOTES} - 1
     * @param time the game time, ticks, with its fraction
     * @return its height share in the column, 0 to 1
     */
    public static double moteHeight(Motion motion, int mote, double time) {
        double speed = motion == Motion.BEAMING ? 0.06 : motion == Motion.CHARGING ? 0.02 : 0.006;
        double phase = (mote * 0.618034) % 1.0;
        double height = (phase + time * speed) % 1.0;
        return height < 0 ? height + 1.0 : height;
    }

    /** A smooth 0-to-1 pulse with the period given, in ticks. */
    static double pulse(double time, double period) {
        return 0.5 + 0.5 * Math.sin(time * 2.0 * Math.PI / period);
    }
}
