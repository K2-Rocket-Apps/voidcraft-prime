package dev.voidcraft.model.fighter;

/** The fighter's twin guns: shots that take time to arrive, and heat that makes a held trigger a poor habit. */
public final class FighterGuns {

    /** A shot's own speed, metres a second, on top of the craft's. */
    public static final double SHOT_SPEED = 420;
    /** How long a shot lives, ticks. */
    public static final int SHOT_TICKS = 24;
    /** Ticks between two shots. */
    public static final int GAP_TICKS = 2;
    /** Heat one shot adds, of 100. */
    public static final double SHOT_HEAT = 5.5;
    /** Heat lost a tick. */
    public static final double COOLING = 1.5;
    /** Once overheated the guns wait until they have cooled to this. */
    public static final double READY = 35;
    /** What one shot takes off a target. */
    public static final double DAMAGE = 8;

    private double heat;
    private boolean jammed;
    private final double most;
    private double credit;

    /** @param most how many shots may be owed at once: 1 for the pilot's own trigger, more for one that hears late */
    public FighterGuns(double most) {
        this.most = most;
        this.credit = most;
    }

    /** One tick passes. */
    public void cool() {
        heat = Math.max(0, heat - COOLING);
        jammed = jammed && heat > READY;
        credit = Math.min(most, credit + 1.0 / GAP_TICKS);
    }

    /** @return whether a shot left the guns */
    public boolean fire() {
        if (jammed || credit < 1) {
            return false;
        }
        credit -= 1;
        heat += SHOT_HEAT;
        if (heat >= 100) {
            heat = 100;
            jammed = true;
        }
        return true;
    }

    /** @return 0 to 100 */
    public double heat() {
        return heat;
    }

    /** @return whether they overheated and are still cooling */
    public boolean jammed() {
        return jammed;
    }

    public void set(double value, boolean nowJammed) {
        heat = value;
        jammed = nowJammed;
    }
}
