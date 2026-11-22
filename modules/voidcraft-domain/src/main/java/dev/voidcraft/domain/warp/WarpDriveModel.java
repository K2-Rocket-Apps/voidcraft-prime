package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.navigation.LegMode;
import java.util.Collection;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * One ship's warp drive, as numbers (Issue #43, ADR-0171 D2): what her coils draw, how big a field a leg needs, how
 * long its transit lasts, and how hot it runs. Built from her live coil records and her mass, so a heavier hull needs
 * a bigger field and a ship with capital coils flies faster. It is also the {@link RouteCostModel} the star map plans
 * her routes with (ADR-0169 D5's hook), so the ETA and energy the Helm sees are her own drive's.
 *
 * <p>Play figures, not physics:
 * <ul>
 *   <li>A full field takes {@value #CHARGE_BASE_SECONDS} s plus {@value #CHARGE_SECONDS_PER_LIGHT_YEAR} s a light-year
 *       of her coils' rated draw, times a mass factor of the square root of her mass over the Endeavour's, kept
 *       between {@value #MIN_MASS_FACTOR} and {@value #MAX_MASS_FACTOR}.</li>
 *   <li>Transit is {@code secondsPerLightYear} (30 by default, an operator setting) divided by her coils' speed
 *       factor, weighted by their draw.</li>
 *   <li>A tick charging at rated draw adds {@value #HEAT_AT_RATED_MICRO} millionths of the coils' heat limit; healthy
 *       coolant sheds {@value #COOLING_MICRO} a tick, damaged coolant {@value #COOLING_FAILED_MICRO}.</li>
 * </ul>
 * Energy is game watt-ticks: a watt-tick is a twentieth of a joule, so the star map's joules are honest.
 *
 * @param coils intact coils
 * @param damaged coils below full health or not operational
 * @param chargeWatts the healthy coils' rated draw while charging
 * @param sustainWatts their draw sustaining the bubble
 * @param speedFactor their speed factor, weighted by draw (1 for no coils)
 * @param massKilograms her mass
 * @param secondsPerLightYear the operator's standard-coil transit time a light-year
 */
public record WarpDriveModel(int coils, int damaged, long chargeWatts, long sustainWatts, double speedFactor,
        double massKilograms, double secondsPerLightYear) implements RouteCostModel {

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

    public WarpDriveModel {
        if (coils < 0 || damaged < 0 || chargeWatts < 0 || sustainWatts < 0 || !(speedFactor > 0)
                || !Double.isFinite(massKilograms) || massKilograms < 0 || !(secondsPerLightYear > 0)) {
            throw new IllegalArgumentException("invalid warp drive model");
        }
    }

    /**
     * @param coilRecords every live coil component of one ship
     * @param massKilograms her mass, from the engine
     * @param secondsPerLightYear the operator's standard-coil transit time a light-year
     * @return her drive
     */
    public static WarpDriveModel of(Collection<ComponentRecord> coilRecords, double massKilograms,
            double secondsPerLightYear) {
        Objects.requireNonNull(coilRecords, "coilRecords");
        int intact = 0;
        int damaged = 0;
        long charge = 0;
        long sustain = 0;
        double weighted = 0;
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
            weighted += tuning.get().chargeWatts() * tuning.get().speedFactor();
        }
        double speed = charge == 0 ? 1.0 : weighted / charge;
        return new WarpDriveModel(intact, damaged, charge, sustain, speed, Math.max(0, massKilograms),
                secondsPerLightYear);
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
        double seconds = (CHARGE_BASE_SECONDS + CHARGE_SECONDS_PER_LIGHT_YEAR * years) * massFactor();
        return Math.max(1L, Math.round(chargeWatts * seconds * TICKS_PER_SECOND));
    }

    /**
     * @param celestialMetres the part of a lane she would fly
     * @return how long its transit lasts, ticks; at least one
     */
    public long transitTicks(double celestialMetres) {
        double years = Math.max(0, celestialMetres) / NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        return Math.max(1L, Math.round(years * secondsPerLightYear / speedFactor * TICKS_PER_SECOND));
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
        return Math.round(CHARGE_BASE_SECONDS * massFactor() + SPIN_UP_SECONDS);
    }

    @Override
    public double warpCelestialMetresPerSecond() {
        // A light-year costs its transit and the charge it adds to the field.
        double secondsPerYear = secondsPerLightYear / speedFactor + CHARGE_SECONDS_PER_LIGHT_YEAR * massFactor();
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
