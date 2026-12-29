package dev.voidcraft.client.warp;

/**
 * Turbulence under way, the same nine seconds in all three warps: something comes down the lane at her, she is struck
 * three times, the last the hardest and each from its own side, and then she is thrown clear of it. The clock is
 * seconds from the first blow, so it starts below zero, with the warning.
 */
public final class TurbulenceMotion {

    /** How long she sees it coming. */
    public static final double WARNING = 2.4;
    /** When she breaks out of it. */
    public static final double CLEAR = 6.1;
    /** When nothing of it is left. */
    public static final double END = 7.9;
    private static final double[] BLOWS = {0, 1.75, 3.9};
    private static final double[] POWER = {0.7, 0.85, 1.3};

    private TurbulenceMotion() {
    }

    /**
     * @param storm how much of the sky is storm, 0 to 1
     * @param front how far off its front is, 1 as it comes in sight, 0 at her bow, below that behind her
     * @param strain how hard the lane shakes between the blows, 0 to 1
     * @param flash the light of the blows, 0 to about 1.3
     * @param clear the rush as she breaks out, 0 to 1
     * @param right how far she is thrown to her right, her lengths
     * @param up how far she is thrown up, her lengths
     * @param along how far she is thrown on, her lengths
     * @param yaw how far her nose swings, radians
     * @param pitch how far her nose lifts, radians
     * @param roll how far she heels over, radians
     */
    public record Frame(double storm, double front, double strain, double flash, double clear, double right, double up,
            double along, double yaw, double pitch, double roll) {
        /** Nothing of it. */
        public static final Frame NONE = new Frame(0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    /**
     * One blow as the shaders draw it.
     *
     * @param side the angle round her bow it comes from, radians
     * @param age seconds since it struck, below zero before
     * @param power how hard, 1 an ordinary one
     */
    public record Blow(double side, double age, double power) {
    }

    /** @return how many blows there are */
    public static int blows() {
        return BLOWS.length;
    }

    /**
     * @param index which blow
     * @param q seconds from the first blow
     * @param seed the turbulence's own number, so that no two come from the same sides
     * @return the blow now
     */
    public static Blow blow(int index, double q, long seed) {
        return new Blow(side(index, seed), q - BLOWS[index], POWER[index]);
    }

    /** Each comes from well round from the one before. */
    private static double side(int index, long seed) {
        double start = (seed * 0.61803398875 % 1 + 1) % 1 * Math.PI * 2;
        return start + index * 2.35;
    }

    /**
     * @param q seconds from the first blow
     * @param seed the turbulence's own number
     * @param calm reduced motion: she is not thrown about, and the light of the blows is a third as bright
     * @return the turbulence now
     */
    public static Frame at(double q, long seed, boolean calm) {
        if (!(q > -WARNING) || q >= END) {
            return Frame.NONE;
        }
        double storm = ease(-1.5, 0.15, q) * (1 - ease(CLEAR, END - 0.3, q));
        double front = q < 0 ? Math.pow(-q / WARNING, 1.35) : -q;
        double strain = Math.max(0.35 * ease(-WARNING, -0.1, q) * (q < 0 ? 1 : 0), storm);
        double clear = ease(CLEAR - 0.15, CLEAR + 0.25, q) * (1 - ease(CLEAR + 0.4, END, q));
        double flash = 0;
        double right = 0;
        double up = 0;
        double yaw = 0;
        double pitch = 0;
        double roll = 0;
        double along = 0;
        for (int i = 0; i < BLOWS.length; i++) {
            double age = q - BLOWS[i];
            if (age < 0) {
                continue;
            }
            double hard = POWER[i];
            flash += hard * Math.exp(-age * 5.5);
            // Knocked off her line at once, dragged back past it, and settling: a heavy ship on a soft spring.
            double thrown = hard * Math.exp(-age * 1.7) * Math.sin(Math.min(age * 14, Math.PI / 2 + age * 3.6));
            double a = side(i, seed);
            right -= Math.sin(a) * thrown;
            up -= Math.cos(a) * thrown;
            roll += (i % 2 == 0 ? 1 : -1) * thrown;
            along -= hard * Math.exp(-age * 2.6) * Math.min(1, age * 12);
        }
        yaw = right * 0.14;
        pitch = up * 0.10;
        if (calm) {
            return new Frame(storm * 0.6, front, 0, flash * 0.33, clear * 0.5, 0, 0, 0, 0, 0, 0);
        }
        return new Frame(storm, front, strain, flash, clear, right * 0.20, up * 0.16, along * 0.22 + clear * 0.55, yaw,
                pitch, roll * 0.42);
    }

    private static double ease(double a, double b, double v) {
        double k = Math.max(0, Math.min(1, (v - a) / (b - a)));
        return k * k * (3 - 2 * k);
    }
}
