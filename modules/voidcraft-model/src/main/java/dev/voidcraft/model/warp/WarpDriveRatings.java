package dev.voidcraft.model.warp;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import java.util.Objects;

/**
 * ADR-0185 (the master plan's B10): each of the three drives' perk and its catch, in the model so the server's drive,
 * the core blocks' tooltips and the star map read one table.
 *
 * <ul>
 *   <li>Warp needs no core. It charges in half the time and is the best drive to chase in (one factor's bonus).</li>
 *   <li>Transwarp needs a Transwarp core. It goes faster the longer the lane (x1 up to 3 light-years, x1.5 over 3, x2
 *       over 10), but it charges for twice as long, at half the heat a tick, so a long charge never overheats her.</li>
 *   <li>Riptide needs a Riptide core. It is hard to follow and hard to see: its wake lasts a quarter as long,
 *       sensors read it from half as far, and hazards trouble it half as much. Its bubble costs half as much again
 *       to hold.</li>
 * </ul>
 */
public final class WarpDriveRatings {

    /** What a drive core draws in a standard class, while its drive is armed. */
    public static final int CORE_WATTS = 60;

    private WarpDriveRatings() {
    }

    /**
     * One drive's multipliers against an ordinary warp's numbers.
     *
     * @param chargeTime the field a leg needs, so the time to charge it at the same draw
     * @param chargeHeat the heat a charging tick adds
     * @param sustain the bubble's sustain draw in transit
     * @param chaseBonus factors added to her own when she chases a ship into warp (PR C)
     * @param wakeLife how long her wake lasts behind her (PR B)
     * @param readRange how far a warp scanner reads her charging field (PR B)
     * @param hazard how much a lane's hazards trouble her
     */
    public record Perks(double chargeTime, double chargeHeat, double sustain, int chaseBonus, double wakeLife,
            double readRange, double hazard) {
        public Perks {
            if (!(chargeTime > 0) || !(chargeHeat > 0) || !(sustain > 0) || chaseBonus < 0 || !(wakeLife > 0)
                    || !(readRange > 0) || !(hazard >= 0)) {
                throw new IllegalArgumentException("invalid drive perks");
            }
        }
    }

    /**
     * @param kind a drive
     * @return its perk and catch
     */
    public static Perks of(Warp.Kind kind) {
        return switch (Objects.requireNonNull(kind, "kind")) {
            case NORMAL -> new Perks(0.5, 1.0, 1.0, 1, 1.0, 1.0, 1.0);
            case TRANSWARP -> new Perks(2.0, 0.5, 1.0, 0, 1.0, 1.0, 1.0);
            case RIPTIDE -> new Perks(1.0, 1.0, 1.5, 0, 0.25, 0.5, 0.5);
        };
    }

    /**
     * @param kind a drive
     * @param laneLightYears the whole lane's length (never what is left of it, so a resumed trip keeps its perk)
     * @return how many times an ordinary warp's speed the drive flies that lane at
     */
    public static double transitSpeed(Warp.Kind kind, double laneLightYears) {
        if (Objects.requireNonNull(kind, "kind") != Warp.Kind.TRANSWARP) {
            return 1.0;
        }
        if (laneLightYears > 10.0) {
            return 2.0;
        }
        return laneLightYears > 3.0 ? 1.5 : 1.0;
    }

    /**
     * @param grade a core's class
     * @return what it draws while its drive is armed: 60 W, scaled by class as a sensor array's draw is
     */
    public static int coreWatts(ComponentGrade grade) {
        return CORE_WATTS * SensorArrayTuning.powerPermille(grade) / 1000;
    }
}
