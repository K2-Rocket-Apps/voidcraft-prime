package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The canonical tick table of {@link TransportTimingProfile} (plan section 4.5, ADR-0152 D5). */
class TransportTimingProfileTest {

    private static final TransportTimingProfile STANDARD = TransportTimingProfile.STANDARD;

    @Test
    @DisplayName("the standard sequence is 60 ticks and commits at tick 32, 1.6 s after energize")
    void standardTable() {
        assertEquals(60, STANDARD.length());
        assertEquals(32, STANDARD.commitTick());
        assertEquals(1.6, STANDARD.commitSeconds(), 1.0e-12);
        assertEquals(40, STANDARD.controlReturnTick());
        assertEquals(6, STANDARD.energyFieldStart());
        assertEquals(16, STANDARD.dematerializeStart());
        assertEquals(28, STANDARD.journalDeadline());
        assertEquals(50, STANDARD.completeStart());
        assertTrue(STANDARD.journalDeadline() < STANDARD.commitTick());
    }

    @Test
    @DisplayName("each tick belongs to the canonical stage")
    void stagesByTick() {
        for (int tick = 0; tick < 70; tick++) {
            TransportStage expected = tick < 16 ? TransportStage.ENERGIZING
                    : tick < 32 ? TransportStage.DEMATERIALIZING
                    : tick == 32 ? TransportStage.COMMIT
                    : tick < 50 ? TransportStage.MATERIALIZING
                    : tick < 60 ? TransportStage.COMPLETING
                    : TransportStage.COMPLETED;
            assertEquals(expected, STANDARD.stageAt(tick), "tick " + tick);
        }
        assertThrows(IllegalArgumentException.class, () -> STANDARD.stageAt(-1));
    }

    @Test
    @DisplayName("a passenger may not act from energize until tick 40, and may before and after")
    void passengerControlLock() {
        assertTrue(STANDARD.passengerMayAct(-1));
        for (int tick = 0; tick < 40; tick++) {
            assertFalse(STANDARD.passengerMayAct(tick), "tick " + tick);
        }
        assertTrue(STANDARD.passengerMayAct(40));
        assertTrue(STANDARD.passengerMayAct(59));
    }

    @Test
    @DisplayName("an out-of-order table is refused, so a profile cannot commit before its journal deadline")
    void orderingEnforced() {
        assertThrows(IllegalArgumentException.class, () -> new TransportTimingProfile(6, 16, 32, 32, 40, 50, 60));
        assertThrows(IllegalArgumentException.class, () -> new TransportTimingProfile(6, 16, 28, 32, 31, 50, 60));
        assertThrows(IllegalArgumentException.class, () -> new TransportTimingProfile(0, 16, 28, 32, 40, 50, 60));
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("involuntary: refuses 47 ticks, accepts 48, commits at 64 by default (plan T1, T12)")
    void involuntaryFloor() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> TransportTimingProfile.involuntary(47));
        TransportTimingProfile floor = TransportTimingProfile.involuntary(48);
        org.junit.jupiter.api.Assertions.assertEquals(48, floor.commitTick());
        org.junit.jupiter.api.Assertions.assertEquals(64, TransportTimingProfile.INVOLUNTARY.commitTick());
        org.junit.jupiter.api.Assertions.assertEquals(TransportStage.COMMIT, floor.stageAt(48));
        org.junit.jupiter.api.Assertions.assertEquals(TransportStage.ENERGIZING, floor.stageAt(31),
                "the warning runs before the dematerialize");
        org.junit.jupiter.api.Assertions.assertEquals(
                TransportTimingProfile.STANDARD.length() - TransportTimingProfile.STANDARD.commitTick(),
                floor.length() - floor.commitTick(), "the arrival keeps the standard spacing");
    }
}
