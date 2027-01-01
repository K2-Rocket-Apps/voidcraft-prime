package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpDriveRatings;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * A ship's route costs from her own drive (ADR-0171 D2) and the drives she has a working core for (ADR-0194): the
 * planner asks it whether she may take a lane that needs Transwarp, and plans that lane as flown by Transwarp,
 * whatever drive she is set to, since that is the only way she can fly it.
 *
 * @param drive her drive as she is set
 * @param flown the drives she can fly now: an ordinary warp always, Transwarp and Riptide only with a working core
 */
public record WarpRouteCosts(WarpDriveModel drive, Set<Warp.Kind> flown) implements RouteCostModel {

    /** Copies the set and makes sure it holds an ordinary warp, which needs no core. */
    public WarpRouteCosts {
        Objects.requireNonNull(drive, "drive");
        EnumSet<Warp.Kind> copy = EnumSet.of(Warp.Kind.NORMAL);
        copy.addAll(Objects.requireNonNull(flown, "flown"));
        flown = Set.copyOf(copy);
    }

    @Override
    public boolean flies(Warp.Kind kind) {
        return flown.contains(kind);
    }

    /** Her drive as the lane needs it flown, at her factor; her own when the lane needs none. */
    private WarpDriveModel by(Optional<Warp.Kind> need) {
        return need.filter(kind -> kind != drive.kind()).map(kind -> drive.flying(kind, drive.factor()))
                .orElse(drive);
    }

    @Override
    public double laneWarpCelestialMetresPerSecond(double laneMetres, Optional<Warp.Kind> need) {
        if (need.isEmpty()) {
            return drive.warpCelestialMetresPerSecond();
        }
        WarpDriveModel model = by(need);
        return speed(model, WarpDriveRatings.transitSpeed(model.kind(),
                Math.max(0, laneMetres) / NavigationChartsParser.METRES_PER_LIGHT_YEAR));
    }

    /** A light-year's transit at the lane's speed and the charge it adds, as {@link WarpDriveModel} plans one. */
    private static double speed(WarpDriveModel model, double laneSpeed) {
        double secondsPerYear = model.secondsPerLightYear() / (model.speedFactor() * laneSpeed)
                + WarpDriveModel.CHARGE_SECONDS_PER_LIGHT_YEAR * model.massFactor()
                        * WarpDriveRatings.of(model.kind()).chargeTime();
        return NavigationChartsParser.METRES_PER_LIGHT_YEAR / secondsPerYear;
    }

    @Override
    public long laneOverheadSeconds(Optional<Warp.Kind> need) {
        return by(need).overheadSeconds(LegMode.WARP);
    }

    @Override
    public OptionalDouble laneEnergyJoules(double laneMetres, Optional<Warp.Kind> need) {
        return by(need).energyJoules(LegMode.WARP, laneMetres);
    }

    @Override
    public double fastestWarpCelestialMetresPerSecond() {
        double fastest = drive.warpCelestialMetresPerSecond();
        if (flies(Warp.Kind.TRANSWARP)) {
            // Transwarp's best lane speed, x2 over a long lane: no lane she can fly is planned faster.
            fastest = Math.max(fastest, speed(by(Optional.of(Warp.Kind.TRANSWARP)), 2.0));
        }
        return fastest;
    }

    @Override
    public double sublightMetresPerSecond() {
        return drive.sublightMetresPerSecond();
    }

    @Override
    public double orbitalMetresPerSecond() {
        return drive.orbitalMetresPerSecond();
    }

    @Override
    public long overheadSeconds(LegMode mode) {
        return drive.overheadSeconds(mode);
    }

    @Override
    public double warpCelestialMetresPerSecond() {
        return drive.warpCelestialMetresPerSecond();
    }

    @Override
    public OptionalDouble energyJoules(LegMode mode, double distanceMetres) {
        return drive.energyJoules(mode, distanceMetres);
    }
}
