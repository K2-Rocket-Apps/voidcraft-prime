package dev.voidcraft.model.presentation;

import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * Light a block emits from committed simulation quantities.
 *
 * <p>Issue #139. The only inputs are values the server already committed: a reactor's alarm and
 * stored heat, a network's carried watts against its rating, and a bridge alert level. There is
 * no client override. Block light is the same 0/5/10/15 ramp the consoles already use for alerts,
 * so a hotter committed state is always strictly brighter.
 */
public final class EmissiveAppearance {

    /** Minecraft's maximum block light. */
    public static final int MAX_LIGHT = 15;

    private EmissiveAppearance() {
    }

    /**
     * Band 0–3 for one reactor from its committed alarm and stored heat.
     *
     * @param alarm the reactor's committed alarm
     * @param heat stored heat units, already committed
     * @return 0 cold, 1 warm, 2 warning, 3 critical or damaging
     */
    public static int reactorBand(ThermalAlarmLevel alarm, int heat) {
        Objects.requireNonNull(alarm, "alarm");
        if (heat < 0) {
            throw new IllegalArgumentException("heat must not be negative, got " + heat);
        }
        if (alarm == ThermalAlarmLevel.DAMAGING || alarm == ThermalAlarmLevel.CRITICAL) {
            return 3;
        }
        if (alarm == ThermalAlarmLevel.WARNING) {
            return 2;
        }
        return heat > 0 ? 1 : 0;
    }

    /**
     * Band 0–3 for a conduit from committed flow and the rating it was judged against.
     *
     * @param flowWatts watts the network or link carried
     * @param ratingWatts the rating those watts were compared with
     * @return 0 idle, then 1/2/3 as the load passes 0, 250 and 750 permille
     */
    public static int conduitBand(int flowWatts, int ratingWatts) {
        if (flowWatts < 0 || ratingWatts < 0) {
            throw new IllegalArgumentException("load terms must not be negative");
        }
        if (flowWatts == 0 || ratingWatts == 0) {
            return 0;
        }
        int permille = (int) Math.min(1000L, (long) flowWatts * 1000L / ratingWatts);
        if (permille < 250) {
            return 1;
        }
        if (permille < 750) {
            return 2;
        }
        return 3;
    }

    /**
     * Block light for a committed bridge alert.
     *
     * @param level the ship's committed alert
     * @return 0, 5, 10, or 15
     */
    public static int alertLight(AlertLevel level) {
        Objects.requireNonNull(level, "level");
        return alertLight(level.ordinal());
    }

    /**
     * Block light for the console's {@code alert_level} property.
     *
     * @param levelOrdinal 0 through 3; values outside that range clamp
     * @return 0, 5, 10, or 15
     */
    public static int alertLight(int levelOrdinal) {
        int level = Math.max(0, Math.min(3, levelOrdinal));
        return lightForBand(level);
    }

    /**
     * Block light for an appearance band.
     *
     * @param band 0 through 3; values outside that range clamp
     * @return {@code band * 5}, so band 3 is {@link #MAX_LIGHT}
     */
    public static int lightForBand(int band) {
        int clamped = Math.max(0, Math.min(3, band));
        return clamped * 5;
    }
}
