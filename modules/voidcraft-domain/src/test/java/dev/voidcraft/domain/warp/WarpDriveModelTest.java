package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.WarpCoilRatings;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Issue #43, ADR-0171 D2 and ADR-0185: a ship's drive numbers, read from her coils, the drive her crew chose and the
 * factor she flies at, and the route costs the star map shows from them.
 */
class WarpDriveModelTest {

    private static final double LY = NavigationChartsParser.METRES_PER_LIGHT_YEAR;
    private static final double MASS = WarpDriveModel.REFERENCE_MASS_KILOGRAMS;

    private static long key = 1;

    private static ComponentRecord coil(ComponentGrade grade) {
        return new ComponentRecord(new ComponentKey(key++), new ShipKey(1), WarpCoilTypes.COIL,
                ComponentOrigin.EXPLICIT, new ComponentPlacement(new BlockCell(0, 0, (int) key), new ModelVector(0, 1,
                        0)), grade.freshHealth(), ComponentOperatingState.OPERATIONAL, new ComponentRevision(1L),
                Optional.empty(), new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION, grade);
    }

    private static List<ComponentRecord> coils(int count, ComponentGrade grade) {
        List<ComponentRecord> coils = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            coils.add(coil(grade));
        }
        return coils;
    }

    private static WarpDriveModel drive(int count, ComponentGrade grade, double mass) {
        return WarpDriveModel.of(coils(count, grade), mass, 30.0);
    }

    /** The field before any drive's charge time: (6 s + 3 s a light-year) of rated draw, times the mass factor. */
    private static long baseField(WarpDriveModel drive, double metres) {
        return Math.round(drive.chargeWatts() * (6 + 3 * metres / LY) * drive.massFactor() * 20);
    }

    @Test
    void aFieldScalesWithTheLaneTheDrawAndTheSquareRootOfMass() {
        // Riptide's charge time is one: the field as it was before the drives differed.
        WarpDriveModel endeavour = drive(8, ComponentGrade.LIGHT, MASS).flying(Kind.RIPTIDE, 3);
        // (6 + 3 x 4.37) s x 400 W x 20 ticks.
        assertEquals(Math.round(400 * (6 + 3 * 4.37) * 20), endeavour.requiredWattTicks(4.37 * LY));
        WarpDriveModel fourTimesHeavier = drive(8, ComponentGrade.LIGHT, 4 * MASS);
        assertEquals(2.0, fourTimesHeavier.massFactor(), 1e-9);
        assertEquals(WarpDriveModel.MAX_MASS_FACTOR, drive(8, ComponentGrade.LIGHT, 1e12).massFactor());
        assertEquals(WarpDriveModel.MIN_MASS_FACTOR, drive(8, ComponentGrade.LIGHT, 1).massFactor());
    }

    @Test
    void transitIsTheOperatorsSecondsALightYearOverTheCoilsSpeed() {
        assertEquals(Math.round(4.37 * 30 * 20), drive(8, ComponentGrade.STANDARD, MASS).transitTicks(4.37 * LY));
        assertEquals(Math.round(4.37 * 30 / 1.4 * 20), drive(8, ComponentGrade.CAPITAL, MASS).transitTicks(4.37 * LY));
        assertTrue(drive(8, ComponentGrade.LIGHT, MASS).transitTicks(4.37 * LY)
                > drive(8, ComponentGrade.STANDARD, MASS).transitTicks(4.37 * LY));
    }

    @Test
    void theStarMapsWarpEnergyIsTheFieldInJoules() {
        WarpDriveModel drive = drive(8, ComponentGrade.STANDARD, MASS);
        assertEquals(drive.requiredWattTicks(2 * LY) / 20.0, drive.energyJoules(LegMode.WARP, 2 * LY).orElseThrow(),
                1e-9);
        assertTrue(drive.energyJoules(LegMode.SUBLIGHT, 1000).isEmpty());
        assertEquals(RouteCostModel.standard().sublightMetresPerSecond(), drive.sublightMetresPerSecond());
        assertTrue(drive.warpCelestialMetresPerSecond() > 0);
    }

    @Test
    void aShipWithoutCoilsChargesNothingAndFallsBackToTheStandardEnergy() {
        WarpDriveModel none = WarpDriveModel.of(List.of(), MASS, 30.0);
        assertEquals(RouteCostModel.standard().energyJoules(LegMode.WARP, LY),
                none.energyJoules(LegMode.WARP, LY));
        assertEquals(Optional.empty(), none.coilClass());
    }

    // ------------------------------------------------------------------------------------------- ADR-0185

    /** Uniform coils at their top factor fly exactly as they did before factors: the class's own speed. */
    @Test
    void uniformCoilsAtTopFlyAsToday() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            WarpDriveModel drive = drive(8, grade, MASS);
            assertEquals(Kind.NORMAL, drive.kind());
            assertEquals(dev.voidcraft.model.warp.WarpFactors.top(grade), drive.factor(), grade.id());
            assertEquals(Math.round(30 / WarpCoilRatings.tuningFor(grade).speedFactor() * 20),
                    drive.transitTicks(LY, LY), grade.id());
        }
    }

    /** Owner's Q18: mixed coils fly at the top factor of the lowest class among them that works. */
    @Test
    void mixedCoilsUseTheLowestClass() {
        List<ComponentRecord> mixed = coils(7, ComponentGrade.CAPITAL);
        mixed.add(coil(ComponentGrade.LIGHT));
        WarpDriveModel drive = WarpDriveModel.of(mixed, MASS, 30.0);
        assertEquals(Optional.of(ComponentGrade.LIGHT), drive.coilClass());
        assertEquals(3, drive.topFactor(Kind.NORMAL, Optional.empty()));
        assertEquals(3, drive.factor());
        assertEquals(7 * 400 + 50, drive.chargeWatts(), "every working coil still draws");
    }

    @Test
    void warpChargesInHalfTranswarpInTwice() {
        WarpDriveModel drive = drive(8, ComponentGrade.STANDARD, MASS);
        long base = baseField(drive, 4 * LY);
        assertEquals(Math.round(base * 0.5), drive.flying(Kind.NORMAL, 5).requiredWattTicks(4 * LY), 1);
        assertEquals(base * 2, drive.flying(Kind.TRANSWARP, 5).requiredWattTicks(4 * LY), 1);
        assertEquals(base, drive.flying(Kind.RIPTIDE, 5).requiredWattTicks(4 * LY), 1);
    }

    /** Transwarp's speed is the lane's length, so a resumed trip keeps the perk its lane earned. */
    @Test
    void transwarpPerkReadsTheLaneNotTheRemainder() {
        WarpDriveModel normal = drive(8, ComponentGrade.STANDARD, MASS);
        WarpDriveModel transwarp = normal.flying(Kind.TRANSWARP, 5);
        long base = normal.transitTicks(2 * LY, 8 * LY);
        assertEquals(Math.round(2 * 30 * 20 / 1.5), transwarp.transitTicks(2 * LY, 8 * LY));
        assertEquals(Math.round(base / 1.5), transwarp.transitTicks(2 * LY, 8 * LY), 1);
        assertEquals(normal.transitTicks(2 * LY, 2 * LY), transwarp.transitTicks(2 * LY, 2 * LY),
                "a short lane earns nothing");
    }

    /** A transwarp or Riptide trip is never so short that her going and her coming overlap. */
    @Test
    void theShapedWaysNeverTakeUnderSixSeconds() {
        WarpDriveModel drive = drive(8, ComponentGrade.STRATEGIC, MASS);
        assertEquals(WarpDriveModel.MIN_SHAPED_TRANSIT_TICKS, drive.flying(Kind.TRANSWARP, 9).transitTicks(1e9, 1e9));
        assertEquals(WarpDriveModel.MIN_SHAPED_TRANSIT_TICKS, drive.flying(Kind.RIPTIDE, 9).transitTicks(1e9, 1e9));
        assertTrue(drive.transitTicks(1e9, 1e9) < WarpDriveModel.MIN_SHAPED_TRANSIT_TICKS, "an ordinary one may");
    }

    @Test
    void riptideSustainsAtOneAndAHalf() {
        WarpDriveModel drive = drive(8, ComponentGrade.CAPITAL, MASS);
        assertEquals(800, drive.sustainWatts());
        assertEquals(1_200, drive.flying(Kind.RIPTIDE, 7).sustainWatts());
        assertEquals(800, drive.flying(Kind.TRANSWARP, 7).sustainWatts());
    }

    @Test
    void lowerFactorSustainsLess() {
        WarpDriveModel drive = drive(8, ComponentGrade.CAPITAL, MASS);
        assertEquals(200, drive.flying(Kind.NORMAL, 3).sustainWatts(), "100 W x 8 x (0.7 / 1.4) squared");
        assertTrue(drive.flying(Kind.NORMAL, 3).transitTicks(LY, LY) > drive.transitTicks(LY, LY), "and goes slower");
    }

    /** Transwarp takes twice as long to charge at half the heat a tick, so a long charge never overheats her. */
    @Test
    void transwarpChargesCool() {
        WarpDriveModel drive = drive(8, ComponentGrade.STANDARD, MASS);
        assertEquals(750, drive.flying(Kind.TRANSWARP, 5).heatMicroAtRated(true));
        assertTrue(drive.flying(Kind.TRANSWARP, 5).heatMicroAtRated(true) < WarpDriveModel.COOLING_MICRO);
        assertEquals(WarpDriveModel.HEAT_AT_RATED_MICRO, drive.heatMicroAtRated(true));
        assertEquals(WarpDriveModel.HEAT_AT_RATED_MICRO, drive.flying(Kind.TRANSWARP, 5).heatMicroAtRated(false));
    }

    @Test
    void cappedByCoreClass() {
        WarpDriveModel drive = drive(8, ComponentGrade.CAPITAL, MASS);
        assertEquals(3, drive.topFactor(Kind.TRANSWARP, Optional.of(ComponentGrade.LIGHT)));
        assertEquals(7, drive.topFactor(Kind.TRANSWARP, Optional.of(ComponentGrade.STRATEGIC)),
                "a bigger core does not outrun her coils");
        assertEquals(7, drive.topFactor(Kind.NORMAL, Optional.of(ComponentGrade.LIGHT)), "Warp needs no core");
    }
}
