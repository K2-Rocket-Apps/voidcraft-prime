package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.model.navigation.LegMode;
import org.junit.jupiter.api.Test;

/** Issue #43, ADR-0171 D2: a ship's drive numbers, and the route costs the star map shows from them. */
class WarpDriveModelTest {

    private static final double LY = NavigationChartsParser.METRES_PER_LIGHT_YEAR;

    private static WarpDriveModel drive(long chargeWatts, double speed, double mass) {
        return new WarpDriveModel(8, 0, chargeWatts, chargeWatts / 4, speed, mass, 30.0);
    }

    @Test
    void aFieldScalesWithTheLaneTheDrawAndTheSquareRootOfMass() {
        WarpDriveModel endeavour = drive(400, 0.7, WarpDriveModel.REFERENCE_MASS_KILOGRAMS);
        // (6 + 3 x 4.37) s x 400 W x 20 ticks.
        assertEquals(Math.round(400 * (6 + 3 * 4.37) * 20), endeavour.requiredWattTicks(4.37 * LY));
        WarpDriveModel fourTimesHeavier = drive(400, 0.7, 4 * WarpDriveModel.REFERENCE_MASS_KILOGRAMS);
        assertEquals(2.0, fourTimesHeavier.massFactor(), 1e-9);
        assertEquals(WarpDriveModel.MAX_MASS_FACTOR, drive(400, 1, 1e12).massFactor());
        assertEquals(WarpDriveModel.MIN_MASS_FACTOR, drive(400, 1, 1).massFactor());
    }

    @Test
    void transitIsTheOperatorsSecondsALightYearOverTheCoilsSpeed() {
        assertEquals(Math.round(4.37 * 30 * 20), drive(800, 1.0, 2.5e6).transitTicks(4.37 * LY));
        assertEquals(Math.round(4.37 * 30 / 1.4 * 20), drive(3200, 1.4, 2.5e6).transitTicks(4.37 * LY));
        assertTrue(drive(400, 0.7, 2.5e6).transitTicks(4.37 * LY) > drive(800, 1.0, 2.5e6).transitTicks(4.37 * LY));
    }

    @Test
    void theStarMapsWarpEnergyIsTheFieldInJoules() {
        WarpDriveModel drive = drive(800, 1.0, 2.5e6);
        assertEquals(drive.requiredWattTicks(2 * LY) / 20.0, drive.energyJoules(LegMode.WARP, 2 * LY).orElseThrow(),
                1e-9);
        assertTrue(drive.energyJoules(LegMode.SUBLIGHT, 1000).isEmpty());
        assertEquals(RouteCostModel.standard().sublightMetresPerSecond(), drive.sublightMetresPerSecond());
        assertTrue(drive.warpCelestialMetresPerSecond() > 0);
    }

    @Test
    void aShipWithoutCoilsChargesNothingAndFallsBackToTheStandardEnergy() {
        WarpDriveModel none = new WarpDriveModel(0, 0, 0, 0, 1.0, 2.5e6, 30.0);
        assertEquals(RouteCostModel.standard().energyJoules(LegMode.WARP, LY),
                none.energyJoules(LegMode.WARP, LY));
    }
}
