package dev.voidcraft.model.warp;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import java.util.Objects;

/**
 * ADR-0186: the warp scanner's class table, as plain data every module may read, so the server's reading, the block
 * tooltips and the tests cannot drift apart. A warp scanner hears another ship's warp field forming: from 5 km in the
 * light class to 60 km in the strategic one, and a Riptide field from half as far. What it may tell its crew grows
 * with its class (the master plan's B9 table):
 *
 * <ul>
 *   <li>light: that a field is charging, and nothing more;</li>
 *   <li>standard: how full it is, and whether she is spinning up;</li>
 *   <li>capital: her coils' class and number, her lane, the system at its end, and her drive;</li>
 *   <li>supercapital: wakes, where a ship that left or arrived went or came from;</li>
 *   <li>strategic: her exact time to arrival.</li>
 * </ul>
 *
 * <p>Her orders, and where she means to go beyond the lane she is on, are never read at any class.
 */
public final class WarpScannerClasses {

    /** The standard scanner block's path in the {@code voidcraft} namespace; the other classes add their suffix. */
    public static final String BLOCK_PATH = "warp_scanner";

    /** What a standard scanner draws, continuously, while it is powered. */
    public static final int STANDARD_WATTS = 120;

    private static final long MINUTE_TICKS = 60L * 20L;

    private WarpScannerClasses() {
    }

    /**
     * @param grade a class
     * @return how far it reads an ordinary or Transwarp field, metres
     */
    public static long rangeMetres(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> 5_000;
            case STANDARD -> 10_000;
            case CAPITAL -> 15_000;
            case SUPERCAPITAL -> 30_000;
            case STRATEGIC -> 60_000;
        };
    }

    /**
     * @param grade a class
     * @param kind the drive whose field is read
     * @return how far it reads that drive's field, metres: Riptide's from half as far
     */
    public static long rangeMetres(ComponentGrade grade, Warp.Kind kind) {
        return Math.round(rangeMetres(grade) * WarpDriveRatings.of(kind).readRange());
    }

    /**
     * @param grade a class
     * @return what it draws while powered: 120 W, costed by class as a sensor array's draw is
     */
    public static int drawWatts(ComponentGrade grade) {
        return STANDARD_WATTS * SensorArrayTuning.powerPermille(grade) / 1000;
    }

    /**
     * @param grade a class
     * @return its full health, the class's own
     */
    public static int maxHealth(ComponentGrade grade) {
        return Objects.requireNonNull(grade, "grade").maxHealth();
    }

    /** @return whether it reads how full a field is and whether she is spinning up (standard and up) */
    public static boolean readsCharge(ComponentGrade grade) {
        return Objects.requireNonNull(grade, "grade").atLeast(ComponentGrade.STANDARD);
    }

    /** @return whether it reads her coils, her lane, its end and her drive (capital and up) */
    public static boolean readsLane(ComponentGrade grade) {
        return Objects.requireNonNull(grade, "grade").atLeast(ComponentGrade.CAPITAL);
    }

    /** @return whether it reads wakes (supercapital and up) */
    public static boolean readsWakes(ComponentGrade grade) {
        return Objects.requireNonNull(grade, "grade").atLeast(ComponentGrade.SUPERCAPITAL);
    }

    /** @return whether it reads her exact time to arrival (strategic) */
    public static boolean readsEta(ComponentGrade grade) {
        return Objects.requireNonNull(grade, "grade") == ComponentGrade.STRATEGIC;
    }

    /**
     * @param grade a class
     * @return how long it can still read an ordinary wake after the ship left or arrived, ticks; 0 when it reads none
     */
    public static long wakeLifeTicks(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT, STANDARD, CAPITAL -> 0;
            case SUPERCAPITAL -> 15 * MINUTE_TICKS;
            case STRATEGIC -> 30 * MINUTE_TICKS;
        };
    }

    /**
     * @param grade a class
     * @param kind the drive that left the wake
     * @return how long it can read that drive's wake, ticks: a Riptide wake a quarter as long
     */
    public static long wakeLifeTicks(ComponentGrade grade, Warp.Kind kind) {
        return Math.round(wakeLifeTicks(grade) * WarpDriveRatings.of(kind).wakeLife());
    }
}
