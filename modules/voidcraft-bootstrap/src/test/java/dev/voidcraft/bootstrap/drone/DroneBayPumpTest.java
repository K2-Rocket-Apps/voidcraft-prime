package dev.voidcraft.bootstrap.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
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
}
