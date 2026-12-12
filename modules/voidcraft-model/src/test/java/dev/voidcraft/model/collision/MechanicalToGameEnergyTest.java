package dev.voidcraft.model.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Issue #660: the joule-to-EU boundary is deterministic, monotonic, saturating and conserving. */
class MechanicalToGameEnergyTest {

    private static final CollisionCalibration RATE = new CollisionCalibration(1, 3, 1000, 5_000_000);

    private static MechanicalToGameEnergy.Converted convert(MechanicalToGameEnergy energy, long joules) {
        return assertInstanceOf(MechanicalToGameEnergy.Converted.class,
                energy.convert(new Joules(joules), CollisionLayerKind.MATERIAL));
    }

    @Test
    void anUncalibratedServerRefusesEveryConversion() {
        MechanicalToGameEnergy.Result result = MechanicalToGameEnergy.REFUSING.convert(new Joules(1_000_000_000L),
                CollisionLayerKind.SHIELD);
        MechanicalToGameEnergy.Refused refused = assertInstanceOf(MechanicalToGameEnergy.Refused.class, result);
        assertTrue(refused.reason().contains("no collision calibration"), refused.reason());
        assertEquals(0, MechanicalToGameEnergy.REFUSING.calibrationVersion());
        assertInstanceOf(MechanicalToGameEnergy.Refused.class,
                CollisionConfig.GATES_OFF.energy().convert(new Joules(5), CollisionLayerKind.HULL_FIELD));
    }

    @Test
    void conversionRoundsTowardLessDamageAndKeepsTheRemainderOnTheJouleLedger() {
        MechanicalToGameEnergy energy = MechanicalToGameEnergy.calibrated(RATE);
        // 3 EU per 1000 J: 999 J is under one whole EU... 333 J pays for 0.999 EU, so none.
        MechanicalToGameEnergy.Converted none = convert(energy, 333);
        assertEquals(0, none.eu());
        assertEquals(0, none.consumed().value());
        assertEquals(333, none.remaining().value());
        // 334 J is 1.002 EU: one EU, paid by 334 J (the fewest joules that grant it), nothing left.
        MechanicalToGameEnergy.Converted one = convert(energy, 334);
        assertEquals(1, one.eu());
        assertEquals(334, one.consumed().value());
        assertEquals(0, one.remaining().value());
        // 1000 J is exactly 3 EU.
        MechanicalToGameEnergy.Converted three = convert(energy, 1000);
        assertEquals(3, three.eu());
        assertEquals(1000, three.consumed().value());
        // 1332 J is 3.996 EU: 3 EU, paid by 1000 J, 332 J stay on the joule ledger.
        MechanicalToGameEnergy.Converted floor = convert(energy, 1332);
        assertEquals(3, floor.eu());
        assertEquals(1000, floor.consumed().value());
        assertEquals(332, floor.remaining().value());
        assertEquals(CollisionLayerKind.MATERIAL, floor.layer());
        assertEquals(1, floor.calibrationVersion());
    }

    @Test
    void convertedEuPlusRemainingJoulesReconcileForTenThousandRandomInputs() {
        Random random = new Random(660);
        for (int i = 0; i < 10_000; i++) {
            long euPerRate = pick(random);
            long joulesPerRate = pick(random);
            if (euPerRate == joulesPerRate) {
                continue;
            }
            CollisionCalibration calibration = new CollisionCalibration(1 + random.nextInt(50), euPerRate,
                    joulesPerRate, 1 + (long) random.nextInt(Integer.MAX_VALUE));
            long joules = random.nextInt(4) == 0 ? Math.abs(random.nextLong() % Long.MAX_VALUE)
                    : (long) random.nextInt(Integer.MAX_VALUE);
            MechanicalToGameEnergy.Converted result = convert(MechanicalToGameEnergy.calibrated(calibration), joules);

            assertEquals(joules, result.consumed().value() + result.remaining().value(),
                    "joules must reconcile for " + calibration + " at " + joules);
            assertTrue(result.eu() <= calibration.maxEuPerConversion());
            // Exact rational reference: floor(J * eu / joules), capped at the bound.
            BigInteger exact = BigInteger.valueOf(joules).multiply(BigInteger.valueOf(calibration.euPerRate()))
                    .divide(BigInteger.valueOf(calibration.joulesPerRate()));
            assertEquals(exact.min(BigInteger.valueOf(calibration.maxEuPerConversion())).longValueExact(),
                    result.eu(), "EU for " + calibration + " at " + joules);
            // "Consumed" is the fewest joules that grant that EU: one joule fewer grants less.
            if (result.consumed().value() > 0 && result.eu() < calibration.maxEuPerConversion()) {
                assertTrue(MechanicalToGameEnergy.euFor(calibration, result.consumed().value() - 1) < result.eu());
            }
            // Deterministic.
            assertEquals(result, convert(MechanicalToGameEnergy.calibrated(calibration), joules));
        }
    }

    private static long pick(Random random) {
        return switch (random.nextInt(3)) {
            case 0 -> 1 + random.nextInt(100);
            case 1 -> 1 + random.nextInt(1_000_000);
            default -> 1 + (long) random.nextInt(Integer.MAX_VALUE);
        };
    }

    @Test
    void conversionIsMonotonicAndSaturates() {
        MechanicalToGameEnergy energy = MechanicalToGameEnergy.calibrated(new CollisionCalibration(1, 7, 100, 50_000));
        long previous = -1;
        for (long joules = 0; joules < 2_000_000; joules += 37) {
            long eu = convert(energy, joules).eu();
            assertTrue(eu >= previous, "EU fell from " + previous + " to " + eu + " at " + joules);
            assertTrue(eu <= 50_000);
            previous = eu;
        }
        MechanicalToGameEnergy.Converted saturated = convert(energy, Long.MAX_VALUE);
        assertEquals(50_000, saturated.eu());
        assertEquals(Long.MAX_VALUE, saturated.consumed().value() + saturated.remaining().value());
        // 50,000 EU costs exactly 700,000 J at 7 EU per 100 J (50,000 * 100 / 7 = 714,285.7, rounded up).
        assertEquals(714_286, saturated.consumed().value());
        assertEquals(50_000, convert(energy, 714_286).eu());
        assertEquals(0, convert(energy, 0).eu());
    }

    @Test
    void theExtremesDoNotOverflow() {
        CollisionCalibration widest = new CollisionCalibration(1, CollisionCalibration.RATE_CEILING,
                CollisionCalibration.RATE_CEILING - 1, CollisionCalibration.EU_CEILING);
        MechanicalToGameEnergy.Converted big = convert(MechanicalToGameEnergy.calibrated(widest), Long.MAX_VALUE);
        assertEquals(CollisionCalibration.EU_CEILING, big.eu());
        assertEquals(Long.MAX_VALUE, big.consumed().value() + big.remaining().value());
        CollisionCalibration thin = new CollisionCalibration(1, 1, CollisionCalibration.RATE_CEILING, 1000);
        MechanicalToGameEnergy.Converted small = convert(MechanicalToGameEnergy.calibrated(thin), Long.MAX_VALUE);
        assertEquals(1000, small.eu());
        assertEquals(1000L * CollisionCalibration.RATE_CEILING, small.consumed().value());
    }

    @Test
    void aLaterCalibrationNeverRewritesAnEarlierConversion() {
        CollisionCalibration first = new CollisionCalibration(1, 3, 1000, 5_000_000);
        CollisionCalibration second = new CollisionCalibration(2, 9, 1000, 5_000_000);
        MechanicalToGameEnergy.Converted before = convert(MechanicalToGameEnergy.calibrated(first), 1_000_000);
        MechanicalToGameEnergy.Converted after = convert(MechanicalToGameEnergy.calibrated(second), 1_000_000);
        assertEquals(3000, before.eu());
        assertEquals(1, before.calibrationVersion());
        assertEquals(9000, after.eu());
        assertEquals(2, after.calibrationVersion());
        // The first result is an immutable value that still says what it was.
        assertEquals(3000, before.eu());
        assertEquals(1, before.calibrationVersion());
    }

    @Test
    void oneEuNeverEqualsOneJoule() {
        assertThrows(IllegalArgumentException.class, () -> new CollisionCalibration(1, 5, 5, 100));
        assertThrows(IllegalArgumentException.class, () -> new CollisionCalibration(1, 1, 1, 100));
        assertThrows(IllegalArgumentException.class, () -> new CollisionCalibration(0, 1, 2, 100));
        assertThrows(IllegalArgumentException.class, () -> new CollisionCalibration(1, 0, 2, 100));
        assertThrows(IllegalArgumentException.class, () -> new CollisionCalibration(1, 1, 2, 0));
        assertThrows(IllegalArgumentException.class, () -> new CollisionCalibration(1, 1,
                CollisionCalibration.RATE_CEILING + 1, 100));
        assertThrows(IllegalArgumentException.class, () -> new Joules(-1));
    }

    @Test
    void theKernelRefusesNegativeInput() {
        assertThrows(IllegalArgumentException.class, () -> MechanicalToGameEnergy.euFor(RATE, -1));
        assertThrows(IllegalArgumentException.class, () -> MechanicalToGameEnergy.joulesFor(RATE, -1));
    }

    @Test
    void theKernelIsPrimitiveArithmeticOnly() throws NoSuchMethodException {
        // Allocation-free by construction: the rate maths takes the calibration and longs and returns a long.
        for (String name : new String[] {"euFor", "joulesFor"}) {
            java.lang.reflect.Method kernel = MechanicalToGameEnergy.class.getMethod(name, CollisionCalibration.class,
                    long.class);
            assertEquals(long.class, kernel.getReturnType(), name);
        }
        long sink = 0;
        for (int i = 0; i < 1_000_000; i++) {
            sink += MechanicalToGameEnergy.joulesFor(RATE, MechanicalToGameEnergy.euFor(RATE, i * 7919L));
        }
        assertTrue(sink > 0);
    }
}
