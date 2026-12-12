package dev.voidcraft.bootstrap.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class DroneBayPumpTest {
    private static final AirlockTuning PUMP = AirlockTuning.defaults();

    @Test
    void emptyStrakeChamberReturnsToSafeCrewPressureFromTheCabinsActualGas() {
        int chamberVolume = 31;
        int cabinVolume = 240;
        double cabin = 101_000;
        double chamber = 0;
        double initialGas = cabin * cabinVolume;
        for (int tick = 0; tick < 1000; tick++) {
            double transfer = DroneBayPump.towardCabin(chamber, chamberVolume, cabin, cabinVolume,
                    cabin, true, true, PUMP, 2400);
            cabin += transfer * 2400 / cabinVolume;
            chamber -= transfer * 2400 / chamberVolume;
        }
        assertEquals(initialGas, chamber * chamberVolume + cabin * cabinVolume, 0.001);
        assertTrue(chamber > 80_000);
        assertTrue(Math.abs(chamber - cabin) <= 500);
    }

    @Test
    void crewCannotSpendItsMinimumReserveOrRunTheParkedPumpAtEquilibrium() {
        double reserve = PUMP.minimumInteriorPressurePascals();
        assertEquals(0, DroneBayPump.towardCabin(0, 31, reserve, 240, reserve, true, true, PUMP, 2400), 0);
        assertEquals(0, DroneBayPump.towardCabin(95_000, 31, 95_400, 240, 95_400, true, true, PUMP, 2400));
    }

    @Test
    void intactBastionChamberNeedsMoreThanTheStallDeadlineToPumpDownAtTheRealRate() {
        int chamberVolume = 64;
        int cabinVolume = 2400;
        double chamber = 101_000;
        double cabin = 101_000;
        double initialGas = chamber * chamberVolume + cabin * cabinVolume;
        double threshold = DecompressionTuning.defaults().pressureInterlockThresholdPascals();
        int ticks = 0;
        while (chamber > threshold && ticks < 2000) {
            double transfer = DroneBayPump.towardCabin(chamber, chamberVolume, cabin, cabinVolume,
                    0, false, false, PUMP, 2400);
            assertTrue(transfer > 0 && transfer <= PUMP.pumpMolesPerTick());
            cabin += transfer * 2400 / cabinVolume;
            chamber -= transfer * 2400 / chamberVolume;
            ticks++;
        }
        assertTrue(ticks > 600, "successful pumping must renew the scheduler's no-progress deadline");
        assertTrue(chamber <= threshold, "the rated pump still reaches the real door interlock threshold");
        assertEquals(initialGas, chamber * chamberVolume + cabin * cabinVolume, 0.001,
                "evacuated gas goes into the cabin; no gas is invented or discarded");
    }

    @Test
    void returnForecastPricesVacuumRefillAndSmallBayParkedConditioningFromRealPressure() {
        double nominal = 101325, molar = 2437.3847164667;
        double threshold = DecompressionTuning.defaults().pressureInterlockThresholdPascals();
        int shaft = DroneBayPump.recoveryTicks(0, 64, nominal, 1509,
                0, true, PUMP, molar, threshold).orElseThrow();
        assertEquals(1265, shaft, "an empty shaft needs repressurization after a vacuum sortie");
        assertTrue(DroneBayPump.recoveryTicks(nominal, 64, nominal, 1509,
                0, true, PUMP, molar, threshold).orElseThrow() > shaft,
                "a currently full shaft will return its gas to the cabin before the recovery refill");
        assertEquals(613, DroneBayPump.recoveryTicks(0, 31, nominal, 1509,
                0, false, PUMP, molar, threshold).orElseThrow(),
                "a small bay refilled while parked must evacuate before taking its drone back");
        assertEquals(0, DroneBayPump.recoveryTicks(nominal, 64, nominal, 1509,
                nominal, true, PUMP, molar, threshold).orElseThrow());
        assertTrue(DroneBayPump.recoveryTicks(nominal, 64, 130000, 1509,
                0, true, PUMP, molar, threshold).orElseThrow() > shaft,
                "gas conserved into the shared cabin increases the future refill budget");

        double chamber = 0, cabin = nominal;
        int actual = 0;
        while (cabin - chamber > threshold && actual <= shaft) {
            double transfer = DroneBayPump.towardCabin(chamber, 64, cabin, 1509,
                    cabin, true, false, PUMP, molar);
            chamber -= transfer * molar / 64;
            cabin += transfer * molar / 1509;
            actual++;
        }
        assertTrue(actual <= shaft && cabin - chamber <= threshold,
                "the fixed-cabin forecast must cover actual conservative gas transfer to the door threshold");
    }

    @Test
    void zeroConditioningNeedsNoReserveWhileInvalidOrExtremePressureCannotBecomeAZeroCost() {
        double threshold = DecompressionTuning.defaults().pressureInterlockThresholdPascals();
        assertEquals(0, DroneBayPump.recoveryTicks(0, 64, 0, 1509,
                0, true, PUMP, 2400, threshold).orElseThrow(),
                "an already depressurized ship at exterior pressure does not require pumping");
        assertTrue(DroneBayPump.recoveryTicks(0, 64, PUMP.minimumInteriorPressurePascals(), 1509,
                0, true, PUMP, 2400, threshold).orElseThrow() > 0,
                "work is priced even when the actual pump must wait for usable cabin gas");
        assertFalse(DroneBayPump.recoveryTicks(Double.NaN, 64, 101325, 1509,
                0, true, PUMP, 2400, threshold).isPresent());
        assertEquals(Integer.MAX_VALUE, DroneBayPump.recoveryTicks(Double.MAX_VALUE, Integer.MAX_VALUE,
                Double.MAX_VALUE, Integer.MAX_VALUE, 0, true, PUMP, 2400, threshold).orElseThrow(),
                "an extreme finite pressure budget saturates rather than overflowing into free flight");
    }

    @Test
    void gasRecoveredDuringLaunchMakesALowCabinPressureReturnFeasible() {
        double chamber = 101325, cabin = PUMP.minimumInteriorPressurePascals(), molar = 2437.3847164667;
        double threshold = DecompressionTuning.defaults().pressureInterlockThresholdPascals();
        int forecast = DroneBayPump.recoveryTicks(chamber, 64, cabin, 1509,
                0, true, PUMP, molar, threshold).orElseThrow();
        for (int stage = 0; stage < 3; stage++) {
            boolean matchCabin = stage != 1;
            if (stage == 2) {
                chamber = 0; // Once opened, the chamber meets the vacuum outside before the drone returns.
            }
            double gas = chamber * 64 + cabin * 1509;
            int ticks = 0;
            while (Math.abs(chamber - (matchCabin ? cabin : 0)) > threshold && ticks < 2000) {
                double transfer = DroneBayPump.towardCabin(chamber, 64, cabin, 1509,
                        matchCabin ? cabin : 0, matchCabin, false, PUMP, molar);
                assertTrue(Math.abs(transfer) > 0, "the real pump must have usable gas throughout this cycle");
                chamber -= transfer * molar / 64;
                cabin += transfer * molar / 1509;
                assertTrue(cabin >= PUMP.minimumInteriorPressurePascals());
                ticks++;
            }
            assertTrue(Math.abs(chamber - (matchCabin ? cabin : 0)) <= threshold);
            assertEquals(gas, chamber * 64 + cabin * 1509, .001);
            if (stage == 2) {
                assertTrue(ticks > 0 && ticks <= forecast,
                        "forecasting from the initial cabin reserve must not veto gas conserved on launch");
            }
        }
    }

    @Test
    void sixSharedChambersPriceTheirConservedGasBeforeAnyOfTheirPumpsMove() {
        double nominal = 101325, molar = 2437.3847164667, threshold = 5000;
        int single = DroneBayPump.recoveryTicks(nominal, 64, nominal, 1509,
                0, true, PUMP, molar, threshold).orElseThrow();
        List<DroneBayPump.Chamber> peers = Collections.nCopies(5, new DroneBayPump.Chamber(nominal, 64));
        int fleet = DroneBayPump.recoveryTicks(nominal, 64, nominal, 1509,
                0, true, PUMP, molar, threshold, peers).orElseThrow();
        assertEquals(1322, single);
        assertEquals(1604, fleet);
        double afterAll = nominal + 6 * nominal * 64 / 1509;
        assertTrue(fleet >= DroneBayPump.recoveryTicks(0, 64, afterAll, 1509,
                0, true, PUMP, molar, threshold).orElseThrow(),
                "a mission must budget the other five shafts before they raise the shared cabin pressure");
    }

    @Test
    void oppositeSignedChambersCannotCancelTransferOrderExtremes() {
        List<DroneBayPump.Chamber> peers = List.of(new DroneBayPump.Chamber(200000, 50));
        int estimate = DroneBayPump.recoveryTicks(0, 50, 100000, 100,
                100000, true, PUMP, 2400, 5000, peers).orElseThrow();
        assertEquals(469, estimate,
                "filling the empty shaft first can lower the cabin to50000Pa before the full peer returns gas");
        int onlyHigh = DroneBayPump.recoveryTicks(100000, 50, 100000, 100,
                100000, true, PUMP, 2400, 5000, peers).orElseThrow();
        assertEquals(estimate, onlyHigh, "either transfer order needs the same largest pressure gap here");
    }

    @Test
    void invalidPeerInputsStayUnavailableAndExtremeFiniteBudgetsNeverBecomeFree() {
        for (DroneBayPump.Chamber peer : List.of(new DroneBayPump.Chamber(Double.NaN, 64),
                new DroneBayPump.Chamber(Double.POSITIVE_INFINITY, 64), new DroneBayPump.Chamber(-1, 64),
                new DroneBayPump.Chamber(101325, 0))) {
            assertTrue(DroneBayPump.recoveryTicks(0, 64, 101325, 1509,
                    0, true, PUMP, 2400, 5000, List.of(peer)).isEmpty());
        }
        assertTrue(DroneBayPump.recoveryTicks(0, 64, 101325, 1509,
                0, true, null, 2400, 5000, List.of()).isEmpty());
        for (double molar : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertTrue(DroneBayPump.recoveryTicks(0, 64, 101325, 1509,
                    0, true, PUMP, molar, 5000, List.of()).isEmpty());
        }
        assertTrue(DroneBayPump.recoveryTicks(0, 64, 101325, 1509, 0, true, PUMP, 2400, 5000,
                Collections.nCopies(DroneFleetSnapshot.MAX_BAYS, new DroneBayPump.Chamber(101325, 64))).isEmpty());
        assertEquals(Integer.MAX_VALUE, DroneBayPump.recoveryTicks(0, 64, 101325, 1, 0, true, PUMP,
                2400, 5000, List.of(new DroneBayPump.Chamber(Double.MAX_VALUE, Integer.MAX_VALUE))).orElseThrow());
        AirlockTuning fast = new AirlockTuning(500, Double.MAX_VALUE, 50000, 48, 100, 16, 16);
        assertEquals(1, DroneBayPump.recoveryTicks(0, 64, 101325, 1509,
                0, true, fast, Double.MAX_VALUE, 5000, List.of()).orElseThrow(),
                "positive pressure work still costs a tick if finite arithmetic underflows toward zero");
    }
}
