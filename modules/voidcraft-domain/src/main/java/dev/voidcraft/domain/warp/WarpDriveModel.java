package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.WarpDriveRatings;
import dev.voidcraft.model.warp.WarpFactors;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * One ship's warp drive, as numbers (Issue #43, ADR-0171 D2, ADR-0185): what her coils draw, how big a field a leg
 * needs, how long its transit lasts, and how hot it runs, for the drive her crew chose and the factor she flies at.
 * Built from her live coil records and her mass, so a heavier hull needs a bigger field and a ship with capital coils
 * flies faster. It is also the {@link RouteCostModel} the star map plans her routes with (ADR-0169 D5's hook), so the
 * ETA and energy the Helm sees are her own drive's.
 *
 * <p>Play figures, not physics:
 * <ul>
 *   <li>A full field takes {@value #CHARGE_BASE_SECONDS} s plus {@value #CHARGE_SECONDS_PER_LIGHT_YEAR} s a light-year
 *       of her coils' rated draw, times a mass factor of the square root of her mass over the Endeavour's, kept
 *       between {@value #MIN_MASS_FACTOR} and {@value #MAX_MASS_FACTOR}, times her drive's charge time (Warp half,
 *       Transwarp twice, Riptide one).</li>
 *   <li>Transit is {@code secondsPerLightYear} (30 by default, an operator setting) divided by her factor's speed and
 *       by her drive's speed on the lane (Transwarp's, read from the whole lane's length). Her coils reach the top
 *       factor of the lowest class among those that work (owner's Q18).</li>
 *   <li>A tick charging at rated draw adds {@value #HEAT_AT_RATED_MICRO} millionths of the coils' heat limit, times her
 *       drive's charge heat; healthy coolant sheds {@value #COOLING_MICRO} a tick, damaged coolant
 *       {@value #COOLING_FAILED_MICRO}.</li>
 *   <li>The bubble's sustain draw is her coils' rated sustain times the square of her factor's speed over her top's,
 *       times her drive's sustain.</li>
 * </ul>
 * Energy is game watt-ticks: a watt-tick is a twentieth of a joule, so the star map's joules are honest.
 *
 * @param coils intact coils
 * @param damaged coils below full health or not operational
 * @param chargeWatts the healthy coils' rated draw while charging
 * @param ratedSustainWatts their rated draw sustaining the bubble at their top factor
 * @param coilClass the lowest class among the healthy coils, empty when none works
 * @param massKilograms her mass
 * @param secondsPerLightYear the operator's standard-coil transit time a light-year
 * @param kind the drive she goes by
 * @param factor the factor she flies at, 1 to 9 (her caller holds it at or under her top)
 */
public record WarpDriveModel(int coils, int damaged, long chargeWatts, long ratedSustainWatts,
        Optional<ComponentGrade> coilClass, double massKilograms, double secondsPerLightYear, Kind kind, int factor)
        implements RouteCostModel {

    /** The mass the drive's numbers are written for: the Endeavour, about 2,500 tonnes. */
    public static final double REFERENCE_MASS_KILOGRAMS = 2.5e6;
    /** Seconds of rated draw any full field takes. */
    public static final double CHARGE_BASE_SECONDS = 6.0;
    /** Seconds of rated draw a light-year of lane adds to the field. */
    public static final double CHARGE_SECONDS_PER_LIGHT_YEAR = 3.0;
    /** The smallest mass factor. */
    public static final double MIN_MASS_FACTOR = 0.5;
    /** The largest mass factor: a capital hull charges for at most two and a half times as long. */
    public static final double MAX_MASS_FACTOR = 2.5;
    /** Seconds spin-up adds before transit (ADR-0171 D3's 60 ticks). */
    public static final double SPIN_UP_SECONDS = 3.0;
    /** Coil heat a tick at rated charge draw adds, millionths of the limit. */
    public static final long HEAT_AT_RATED_MICRO = 1_500L;
    /** Coil heat healthy coolant sheds a tick, millionths of the limit. */
    public static final long COOLING_MICRO = 1_000L;
    /** Coil heat damaged coolant sheds a tick. */
    public static final long COOLING_FAILED_MICRO = 100L;
    /** Server ticks a second. */
    public static final int TICKS_PER_SECOND = 20;
    /** The shortest transwarp or Riptide trip, 6 s: never so short that her going and her coming overlap. */
    public static final long MIN_SHAPED_TRANSIT_TICKS = 120;

    public WarpDriveModel {
        Objects.requireNonNull(coilClass, "coilClass");
        Objects.requireNonNull(kind, "kind");
        if (coils < 0 || damaged < 0 || chargeWatts < 0 || ratedSustainWatts < 0
                || !Double.isFinite(massKilograms) || massKilograms < 0 || !(secondsPerLightYear > 0)
                || factor < WarpFactors.MIN || factor > WarpFactors.MAX) {
            throw new IllegalArgumentException("invalid warp drive model");
        }
    }

    /**
     * @param coilRecords every live coil component of one ship
     * @param massKilograms her mass, from the engine
     * @param secondsPerLightYear the operator's standard-coil transit time a light-year
     * @return her drive, going by plain Warp at her coils' top factor
     */
    public static WarpDriveModel of(Collection<ComponentRecord> coilRecords, double massKilograms,
            double secondsPerLightYear) {
        Objects.requireNonNull(coilRecords, "coilRecords");
        int intact = 0;
        int damaged = 0;
        long charge = 0;
        long sustain = 0;
        ComponentGrade lowest = null;
        for (ComponentRecord record : coilRecords) {
            var tuning = WarpCoilTypes.tuningOf(record);
            if (tuning.isEmpty() || !WarpCoilTypes.intact(record)) {
                continue;
            }
            intact++;
            if (!WarpCoilTypes.healthy(record)) {
                damaged++;
                continue;
            }
            charge += tuning.get().chargeWatts();
            sustain += tuning.get().sustainWatts();
            if (lowest == null || WarpFactors.top(record.grade()) < WarpFactors.top(lowest)) {
                lowest = record.grade();
            }
        }
        Optional<ComponentGrade> coilClass = Optional.ofNullable(lowest);
        return new WarpDriveModel(intact, damaged, charge, sustain, coilClass, Math.max(0, massKilograms),
                secondsPerLightYear, Kind.NORMAL, topOf(coilClass));
    }

    /**
     * @param way the drive she goes by
     * @param asked the factor she flies at, 1 to 9
     * @return her drive going that way at that factor
     */
    public WarpDriveModel flying(Kind way, int asked) {
        return new WarpDriveModel(coils, damaged, chargeWatts, ratedSustainWatts, coilClass, massKilograms,
                secondsPerLightYear, way, asked);
    }

    /**
     * @param way a drive
     * @param core the class of her working core for it, when it needs one
     * @return the highest factor she can fly that drive at: her coils' top, held to her core's top when it needs one
     */
    public int topFactor(Kind way, Optional<ComponentGrade> core) {
        int coilTop = topOf(coilClass);
        if (way == Kind.NORMAL || core.isEmpty()) {
            return coilTop;
        }
        return Math.min(coilTop, WarpFactors.top(core.get()));
    }

    /** Her coils' top factor, or a standard coil's for a ship with no working coil (she cannot warp anyway). */
    private static int topOf(Optional<ComponentGrade> coilClass) {
        return WarpFactors.top(coilClass.orElse(ComponentGrade.STANDARD));
    }

    /** @return how fast her factor flies, against a standard coil's light-year in 30 s */
    public double speedFactor() {
        return WarpFactors.speed(factor);
    }

    /** @return what her coils draw holding a full field or sustaining the bubble at her factor, by her drive */
    public long sustainWatts() {
        double scale = coilClass.map(grade -> WarpFactors.sustainScale(Math.min(factor, topOf(coilClass)), grade))
                .orElse(1.0);
        return Math.round(ratedSustainWatts * scale * WarpDriveRatings.of(kind).sustain());
    }

    /**
     * @param charging whether the coils are charging the field (rather than sustaining a bubble in transit)
     * @return the coil heat a tick at rated draw adds, millionths of the limit
     */
    public long heatMicroAtRated(boolean charging) {
        return charging ? Math.round(HEAT_AT_RATED_MICRO * WarpDriveRatings.of(kind).chargeHeat())
                : HEAT_AT_RATED_MICRO;
    }

    /** @return the mass factor her field scales by */
    public double massFactor() {
        double factor = Math.sqrt(massKilograms / REFERENCE_MASS_KILOGRAMS);
        return Math.max(MIN_MASS_FACTOR, Math.min(MAX_MASS_FACTOR, factor));
    }

    /**
     * @param celestialMetres the part of a lane she would fly
     * @return the field a full charge holds for it, watt-ticks; at least one
     */
    public long requiredWattTicks(double celestialMetres) {
        double years = Math.max(0, celestialMetres) / NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        double seconds = (CHARGE_BASE_SECONDS + CHARGE_SECONDS_PER_LIGHT_YEAR * years) * massFactor()
                * WarpDriveRatings.of(kind).chargeTime();
        return Math.max(1L, Math.round(chargeWatts * seconds * TICKS_PER_SECOND));
    }

    /**
     * @param celestialMetres a whole lane she would fly
     * @return how long its transit lasts, ticks; at least one
     */
    public long transitTicks(double celestialMetres) {
        return transitTicks(celestialMetres, celestialMetres);
    }

    /**
     * @param remainingMetres the part of a lane she would fly
     * @param laneMetres the whole lane's length, which Transwarp's speed is read from
     * @return how long its transit lasts, ticks; at least one, and for Transwarp and Riptide at least
     *     {@link #MIN_SHAPED_TRANSIT_TICKS}
     */
    public long transitTicks(double remainingMetres, double laneMetres) {
        double years = Math.max(0, remainingMetres) / NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        double laneYears = Math.max(0, laneMetres) / NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        double speed = speedFactor() * WarpDriveRatings.transitSpeed(kind, laneYears);
        long ticks = Math.max(1L, Math.round(years * secondsPerLightYear / speed * TICKS_PER_SECOND));
        return kind == Kind.NORMAL ? ticks : Math.max(MIN_SHAPED_TRANSIT_TICKS, ticks);
    }

    /**
     * @param coolingFailed whether a reactor's cooling is damaged
     * @return the coil heat her coolant sheds a tick
     */
    public long coolingMicroPerTick(boolean coolingFailed) {
        return coolingFailed ? COOLING_FAILED_MICRO : COOLING_MICRO;
    }

    @Override
    public double sublightMetresPerSecond() {
        return RouteCostModel.standard().sublightMetresPerSecond();
    }

    @Override
    public double orbitalMetresPerSecond() {
        return RouteCostModel.standard().orbitalMetresPerSecond();
    }

    @Override
    public long overheadSeconds(LegMode mode) {
        if (mode != LegMode.WARP) {
            return RouteCostModel.standard().overheadSeconds(mode);
        }
        return Math.round(CHARGE_BASE_SECONDS * massFactor() * WarpDriveRatings.of(kind).chargeTime()
                + SPIN_UP_SECONDS);
    }

    @Override
    public double warpCelestialMetresPerSecond() {
        // A light-year costs its transit and the charge it adds to the field. Transwarp's lane speed is not known
        // here (the star map asks per light-year), so it is planned at its slowest, x1: an ETA it can only beat.
        double secondsPerYear = secondsPerLightYear / speedFactor()
                + CHARGE_SECONDS_PER_LIGHT_YEAR * massFactor() * WarpDriveRatings.of(kind).chargeTime();
        return NavigationChartsParser.METRES_PER_LIGHT_YEAR / secondsPerYear;
    }

    @Override
    public OptionalDouble energyJoules(LegMode mode, double distanceMetres) {
        if (mode != LegMode.WARP || chargeWatts == 0) {
            return RouteCostModel.standard().energyJoules(mode, distanceMetres);
        }
        return OptionalDouble.of(requiredWattTicks(distanceMetres) / (double) TICKS_PER_SECOND);
    }
}
