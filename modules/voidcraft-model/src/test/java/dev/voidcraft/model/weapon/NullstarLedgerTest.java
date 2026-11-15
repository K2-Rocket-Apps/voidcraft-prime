package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.EnergyAccount;
import java.util.Random;
import org.junit.jupiter.api.Test;

class NullstarLedgerTest {
    @Test
    void shipHitCascadeBalancesExactly() {
        NullstarLedger l = NullstarLedger.open(250_000);
        l.submit(4_000);
        // shield 3000, field 500, armour 64, toughness 288, stopped 0, personnel 48, leftover 100
        l.settle(new EnergyAccount(4_000, 3_000, 0, 500, 64, 288, 100, 0, 500, 48), false);
        assertEquals(3_000, l.get(NullstarLedger.Bucket.SHIELD));
        assertEquals(500, l.get(NullstarLedger.Bucket.FIELD));
        assertEquals(64, l.get(NullstarLedger.Bucket.ARMOR));
        assertEquals(288, l.get(NullstarLedger.Bucket.INTEGRITY));
        assertEquals(48, l.get(NullstarLedger.Bucket.PERSONNEL_PATH));
        assertEquals(246_100, l.pool());
        assertEquals(0, l.inFlight());
        assertTrue(l.balanced());
    }

    @Test
    void randomSequencesNeverCreateOrLoseEnergy() {
        for (long seed = 0; seed < 1_000; seed++) {
            Random r = new Random(seed);
            NullstarLedger l = NullstarLedger.open(250_000);
            for (int step = 0; step < 200 && l.pool() > 0; step++) {
                long eu = 1 + r.nextInt((int) Math.min(l.pool(), 10_000));
                switch (r.nextInt(4)) {
                    case 0 -> l.spendFromPool(NullstarLedger.Bucket.TERRAIN, eu);
                    case 1 -> l.spendFromPool(NullstarLedger.Bucket.PERSONNEL_RADIAL, eu);
                    case 2 -> {
                        l.submit(eu);
                        l.refuse(eu);
                    }
                    default -> {
                        l.submit(eu);
                        int e = (int) eu;
                        l.settle(new EnergyAccount(e, e / 2, 0, e - e / 2, 0, 0, e - e / 2, 0), true);
                    }
                }
                assertTrue(l.balanced(), "seed " + seed);
            }
            l.closeRemainder(NullstarLedger.Bucket.DISSIPATED_HELD);
            l.close();
            assertEquals(0, l.pool());
            assertTrue(l.balanced());
        }
    }

    @Test
    void lateOutcomeAfterCloseIsDissipatedLate() {
        NullstarLedger l = NullstarLedger.open(1_000);
        l.submit(400);
        l.closeRemainder(NullstarLedger.Bucket.DISSIPATED_VACUUM);
        l.close();
        assertEquals(400, l.get(NullstarLedger.Bucket.DISSIPATED_LATE));
        assertTrue(l.balanced());
    }

    @Test
    void overdrawAndNegativeAreRejectedWithoutMutation() {
        NullstarLedger l = NullstarLedger.open(1_000);
        assertThrows(IllegalArgumentException.class, () -> l.submit(1_001));
        assertThrows(IllegalArgumentException.class, () -> l.submit(-1));
        assertThrows(IllegalArgumentException.class, () -> l.refuse(1));
        assertThrows(IllegalArgumentException.class,
                () -> l.refundToPool(NullstarLedger.Bucket.TERRAIN, 1));
        assertEquals(1_000, l.pool());
        assertTrue(l.balanced());
    }

    @Test
    void refundReturnsBucketEnergyToPool() {
        NullstarLedger l = NullstarLedger.open(1_000);
        l.spendFromPool(NullstarLedger.Bucket.TERRAIN, 300);
        l.refundToPool(NullstarLedger.Bucket.TERRAIN, 100);
        assertEquals(200, l.get(NullstarLedger.Bucket.TERRAIN));
        assertEquals(800, l.pool());
        assertTrue(l.balanced());
    }
}
