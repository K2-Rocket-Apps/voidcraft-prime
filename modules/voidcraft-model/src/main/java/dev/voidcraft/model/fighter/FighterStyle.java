package dev.voidcraft.model.fighter;

/**
 * The three ways the Halcyon fighter flies. Each is a whole set of numbers, so switching changes how she turns, holds
 * her line, boosts and aims, not only how the mouse is read.
 */
public enum FighterStyle {

    /** Snappy and forgiving: she goes where she points, and the guns reach well off the nose. */
    ARCADE(1, "ARCADE", new Tuning(55, 95, 160, 70, 90, 30, 3.5, 200, 150, 45, 0.9, 0.75, 0.45, 14, 30, 14, 8,
            24, 16, 0, 1.3, 0.9)),
    /** Mass and momentum: she slides, and flight assist can be switched off to coast while the nose turns free. */
    SIM_LITE(2, "SIM-LITE", new Tuning(45, 90, 140, 32, 32, 25, 1.6, 26, 88, 40, 0.85, 0.6, 0.35, 5, 14, 4, 6,
            20, 9, 0, 0, 0)),
    /** Boost, drift turns and a half-second flip: the most to manage and the most to gain. */
    DOGFIGHT(3, "DOGFIGHT", new Tuning(55, 110, 190, 55, 70, 32, 2.2, 90, 118, 55, 0.72, 0.52, 0.3, 10, 22, 7, 7,
            30, 13, 30, 0.9, 0));

    /**
     * One style's numbers. Speeds are metres a second, accelerations metres a second squared, angles degrees.
     *
     * @param cruise the speed with the throttle left alone
     * @param max the fastest without boost
     * @param boost the speed boost reaches for
     * @param push how hard she speeds up
     * @param brake how hard she slows down
     * @param strafe the fastest sideways or up and down
     * @param grip how quickly sideways drift is taken out, a second
     * @param gripLimit the most acceleration that may be spent on it
     * @param turn the fastest turn, degrees a second, at {@code corner} speed
     * @param corner the speed she turns best at
     * @param slowTurn share of {@code turn} left standing still
     * @param fastTurn share of {@code turn} left at {@code max}
     * @param boostTurn share of {@code turn} left at {@code boost}
     * @param snap how quickly a turn starts and stops, radians a second squared
     * @param lead how far the pilot's aim may run ahead of the nose, degrees
     * @param gimbal how far off the nose the guns bear, degrees
     * @param reach how near a shot must pass to hit, metres (the target's own size included)
     * @param drain boost energy spent a second, of 100
     * @param regen boost energy won back a second
     * @param flipCost boost energy a flip costs; 0 when this style has none
     * @param bank how much she banks into a turn
     * @param level how strongly the horizon is brought level when the pilot does not roll, a second
     */
    public record Tuning(double cruise, double max, double boost, double push, double brake, double strafe,
            double grip, double gripLimit, double turn, double corner, double slowTurn, double fastTurn,
            double boostTurn, double snap, double lead, double gimbal, double reach, double drain, double regen,
            double flipCost, double bank, double level) {

        /** @return a copy flown by a drone: slower and slower to turn by these shares */
        public Tuning scaled(double speed, double agility) {
            return new Tuning(cruise * speed, max * speed, boost * speed, push * speed, brake * speed, strafe * speed,
                    grip, gripLimit * agility, turn * agility, corner * speed, slowTurn, fastTurn, boostTurn,
                    snap * agility, lead, gimbal, reach, drain, regen, flipCost, bank, level);
        }
    }

    private final int id;
    private final String label;
    private final Tuning tuning;

    FighterStyle(int id, String label, Tuning tuning) {
        this.id = id;
        this.label = label;
        this.tuning = tuning;
    }

    /** @return its number on the wire and on the keyboard */
    public int id() {
        return id;
    }

    /** @return the name on the HUD */
    public String label() {
        return label;
    }

    /** @return its numbers */
    public Tuning tuning() {
        return tuning;
    }

    /** @return whether flight assist can be switched off */
    public boolean assistCanBeOff() {
        return this == SIM_LITE;
    }

    /** @return whether the throttle is a lever that stays where it is put, not a pedal that springs back */
    public boolean lever() {
        return this != ARCADE;
    }

    /** @return the style with a number; ARCADE for one that is not known */
    public static FighterStyle fromId(int id) {
        for (FighterStyle style : values()) {
            if (style.id == id) {
                return style;
            }
        }
        return ARCADE;
    }
}
