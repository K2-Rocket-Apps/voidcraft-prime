package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.lab.LabFeet;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabKeel;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Seat;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The ships the crash lab loads are the ships of the game. The list below was written from another program that read
 * the same builders, before this loader was: blocks with the stone plate, stone left of the plate, size, tonnes as the
 * game weighs her now, and centre of mass. When a ship is changed on purpose, change her line with her.
 *
 * <p>That program left out blocks nothing can touch. They and their weight are added here by hand: 4 breach fields of
 * 1 kg on the Bastion, and 21 flowers of 10 kg on the Tempest and 29 on the Cosco.
 *
 * <p>After the power and warp refits the rows for Endeavours 2, 4 and 5, Concordance, Bastion and Thessaly were
 * counted directly from their game blueprints. Start with a 7 by 7 stone plate, replace cells including air, and
 * sum each non-air block's mass times its centre before dividing by total mass. No lab loader or solver is involved.
 */
class LabShipsTest {

    private static final String SHIPS = """
            escape_pod 46 0 3x5x4 49.000 0.500 2.194 0.969
            shuttle 203 0 7x4x9 203.000 0.500 1.993 0.298
            tow_drone 67 49 7x3x7 167.500 0.500 0.903 0.500
            tow_corvette 98 49 7x3x11 219.500 0.500 0.946 0.468
            tow_tug 155 49 9x3x15 326.000 0.482 1.133 0.534
            capture_corvette 168 49 7x5x11 394.500 0.500 1.862 0.482
            survey_skiff 348 49 7x6x14 421.500 0.500 2.635 0.422
            fleet_corvette 417 47 10x11x14 513.850 0.817 3.091 -2.945
            fleet_torpedo_boat 425 47 10x11x14 520.350 0.810 3.092 -2.968
            shield_gunboat 556 48 11x12x14 677.500 -0.482 3.985 -3.283
            halcyon 691 0 15x5x23 691.000 0.504 2.331 -0.008
            target_drone 966 49 14x15x9 1462.450 0.241 5.180 0.238
            resolute 1328 49 15x24x12 2103.500 6.263 6.495 4.344
            shield_bastion 1647 49 15x16x17 2317.600 0.445 5.434 0.421
            tender 1722 0 23x10x23 1725.000 -1.219 4.593 -4.743
            endeavour 2436 48 27x10x48 2516.200 0.456 4.366 3.406
            endeavour2 2436 48 27x10x48 2551.200 0.456 4.326 3.394
            endeavour3 2436 48 27x10x48 2516.200 0.456 4.366 3.406
            endeavour4 2436 48 27x10x48 4661.200 0.453 4.362 3.305
            endeavour5 2436 48 27x10x48 7261.200 0.461 4.290 3.201
            raider 7418 49 32x22x17 11088.300 -3.963 9.507 -4.253
            strake 10729 0 41x14x100 10908.900 0.467 4.646 -7.046
            horizon 16980 49 41x23x83 17226.800 0.472 11.048 -5.082
            concordance 147278 0 164x84x188 471839.250 -0.058 13.953 -0.047
            aeternum 166138 49 164x62x238 523315.500 0.023 31.314 -14.247
            bastion 203379 0 80x40x190 205608.804 -0.004 19.542 -19.290
            thessaly 234695 49 60x42x240 538808.300 -0.001 16.856 -10.309
            tempest 243758 49 134x86x259 250902.065 -0.102 51.214 58.987
            cosco 1180293 49 266x157x523 1200570.025 -0.071 101.411 120.997
            """;

    static Stream<String> small() {
        return SHIPS.lines().filter(line -> LabShips.small().contains(line.split(" ")[0]));
    }

    static Stream<String> capital() {
        return SHIPS.lines().filter(line -> LabShips.CAPITAL.contains(line.split(" ")[0]));
    }

    @Test
    void thereAreTwentyNineShips() {
        assertEquals(SHIPS.lines().map(line -> line.split(" ")[0]).toList(), LabShips.names());
        assertEquals(29, LabShips.names().size());
        assertEquals(23, LabShips.small().size());
    }

    @ParameterizedTest
    @MethodSource("small")
    void sheIsTheShipOfTheGame(String line) {
        compare(line);
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest
    @MethodSource("capital")
    void theCapitalShipsAreTheShipsOfTheGame(String line) {
        compare(line);
    }

    private static void compare(String line) {
        String[] want = line.split(" ");
        LabHull ship = Crashes.withPlate(want[0]);
        assertEquals(Integer.parseInt(want[1]), ship.count(), "blocks");
        assertEquals(Integer.parseInt(want[2]), ship.plate().count(), "stone plate");
        int[] low = {9999, 9999, 9999};
        int[] high = {-9999, -9999, -9999};
        for (int index = 0; index < ship.count(); index++) {
            BlockCell cell = ship.cell(index);
            int[] at = {cell.x(), cell.y(), cell.z()};
            for (int axis = 0; axis < 3; axis++) {
                low[axis] = Math.min(low[axis], at[axis]);
                high[axis] = Math.max(high[axis], at[axis]);
            }
        }
        assertEquals(want[3], (high[0] - low[0] + 1) + "x" + (high[1] - low[1] + 1) + "x" + (high[2] - low[2] + 1));
        BodyMass mass = new EngineBody(BodyStart.hull(new BodyId(1), ship.with(Crashes.TODAY), BodyMotion.still(
                WorldPoint.ORIGIN, Rotation.IDENTITY)), Crashes.TODAY).mass();
        assertEquals(Double.parseDouble(want[4]), mass.kilograms() / 1000, 0.001, "tonnes");
        assertEquals(Double.parseDouble(want[5]), mass.centre().x(), 0.0011, "centre, x");
        assertEquals(Double.parseDouble(want[6]), mass.centre().y(), 0.0011, "centre, y");
        assertEquals(Double.parseDouble(want[7]), mass.centre().z(), 0.0011, "centre, z");
        assertEquals(ship.count() - ship.plate().count(), ship.withoutPlate().count(), "blocks without the plate");
    }

    /** Hand sums: what the lowest layer holds, as a share of her weight, without the plate. */
    static Stream<Arguments> keels() {
        return Stream.of(Arguments.of("horizon", 0.26), Arguments.of("raider", 0.04),
                Arguments.of("shield_bastion", 0.05), Arguments.of("target_drone", 0.08),
                Arguments.of("endeavour", 3.07));
    }

    @ParameterizedTest
    @MethodSource("keels")
    void theKeelSumIsTheOneMadeByHand(String name, double share) {
        LabKeel keel = LabKeel.onRock(Crashes.ship(name), Crashes.TODAY);
        assertEquals(share, keel.share(), 0.005);
        assertEquals(share >= LabKeel.SPARE, keel.carriesHer());
    }

    @Test
    void theSoilSumIsTheOneMadeByHand() {
        assertEquals(2.9, LabKeel.onRock(Crashes.ship("raider"), Crashes.TODAY).depthInSoil(Crashes.TODAY, 1.0)
                .orElseThrow(), 0.051);
    }

    @Test
    void feetAreCountedAndPlacedUnderHer() {
        LabHull endeavour = Crashes.ship("endeavour");
        double kilograms = LabKeel.onRock(endeavour, Crashes.TODAY).kilograms();
        assertEquals(List.of(38, 9, 5), Stream.of(10, 4, 2).map(speed -> LabFeet.needed(kilograms, speed)).toList());
        LabFeet feet = LabFeet.under(endeavour, Crashes.TODAY, 2);
        LabKeel keel = LabKeel.onRock(feet.hull(), Crashes.TODAY);
        assertEquals(6, feet.feet().size());
        assertEquals(6, keel.cells());
        assertTrue(keel.balanced(), "she would tip over on her feet");
        feet.feet().forEach(foot -> assertEquals(feet.hull().cell(0).y(), foot.cell().y()));
        assertEquals(LabTables.block("voidcraft:landing_gear"), feet.hull().block(0));
    }

    @Test
    void aSecondShipStandsWhereTheBackCarriesHer() {
        LabHull endeavour = Crashes.ship("endeavour");
        Seat seat = Seat.find(endeavour, endeavour, Crashes.TODAY).orElseThrow();
        // Straight above her centre of mass is past the last block that touches, so she would tip over there.
        assertEquals("0 10 9 17", seat.x() + " " + seat.z() + " " + seat.height() + " " + seat.cells());
        assertEquals(1.65, seat.share(), 0.005);
        assertTrue(Seat.find(Crashes.ship("raider"), Crashes.ship("raider"), Crashes.TODAY).isEmpty(), "raider");
        assertTrue(Seat.find(Crashes.ship("raider"), Crashes.ship("tow_drone"), Crashes.TODAY).isPresent(), "drone");
    }

    /** A stone that sticks out over the edge of the back below would tear off. */
    @Test
    void aShipOnStoneStandsOnAnotherOnlyWithAllOfIt() {
        LabHull drone = Crashes.ship("tow_drone");
        assertEquals(9, Seat.find(Crashes.ship("raider"), drone, Crashes.TODAY).orElseThrow().cells());
        LabHull pod = Crashes.ship("escape_pod");
        assertTrue(Seat.find(pod, drone, Crashes.TODAY).isEmpty(), "three of the nine stones hang over the pod's edge");
        assertTrue(Seat.find(Crashes.ship("shuttle"), pod, Crashes.TODAY).isPresent(), "a pod on a shuttle");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"raider", "shield_bastion", "fleet_corvette"})
    void feetForSoilHoldAShipOnStoneAboveTheGround(String name) {
        LabHull ship = Crashes.ship(name);
        LabHull onFeet = assertDoesNotThrow(() -> LabFeet.onSoil(ship, Crashes.TODAY, 2.0)).hull();
        double deep = LabKeel.onRock(onFeet, Crashes.TODAY).depthInSoil(Crashes.TODAY, 2.0).orElseThrow();
        assertTrue(deep <= ship.cell(0).y() - onFeet.cell(0).y() - 0.5, () -> "she stops " + deep + " deep");
    }

    @Test
    void stoneLegsAreHersAndStay() {
        assertTrue(LabFeet.standsOnStone(Crashes.ship("raider")), "raider");
        assertTrue(LabFeet.standsOnStone(Crashes.ship("target_drone")), "target drone");
        assertTrue(!LabFeet.standsOnStone(Crashes.ship("endeavour")), "endeavour");
    }
}
