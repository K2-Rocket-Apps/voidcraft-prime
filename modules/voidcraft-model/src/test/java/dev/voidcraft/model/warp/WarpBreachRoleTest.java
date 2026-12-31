package dev.voidcraft.model.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** ADR-0187: everyone in the bubble a ship breaks into feels it; those already with its host more weakly. */
class WarpBreachRoleTest {

    @Test
    void theMateIsAppendedSoTheWireNumbersStand() {
        assertEquals(0, Warp.BreachRole.CHASER.ordinal());
        assertEquals(1, Warp.BreachRole.HOST.ordinal());
        assertEquals(2, Warp.BreachRole.MATE.ordinal());
    }

    @Test
    void aMateFeelsTheShakeAtItsShareForAsLong() {
        Warp.Breach tear = Warp.Breach.tear(Warp.BreachRole.HOST, 41, 9, 1);
        Warp.Breach mate = tear.toldTo(Warp.BreachRole.MATE);
        assertEquals(Warp.BreachRole.MATE, mate.role());
        assertEquals(Warp.Breach.TEAR_PERMILLE * Warp.Breach.MATE_SHARE_PERMILLE / 1000, mate.shakePermille());
        assertEquals(tear.shakeTicks(), mate.shakeTicks());
        assertEquals(tear.stage(), mate.stage());
        assertEquals(tear.host(), mate.host());
        assertEquals(tear.guest(), mate.guest());
        assertEquals(tear.side(), mate.side());
        assertEquals(tear.tearInTicks(), mate.tearInTicks());

        Warp.Breach strain = new Warp.Breach(Warp.BreachStage.BREAKING_IN, Warp.BreachRole.HOST, 41, 9, 0, 100,
                Warp.Breach.STRAIN_PERMILLE, 100);
        assertEquals(Warp.Breach.STRAIN_PERMILLE * Warp.Breach.MATE_SHARE_PERMILLE / 1000,
                strain.toldTo(Warp.BreachRole.MATE).shakePermille());
        assertEquals(strain, strain.toldTo(Warp.BreachRole.HOST), "the host and the chaser feel it whole");
        assertEquals(Warp.Breach.TEAR_PERMILLE, tear.toldTo(Warp.BreachRole.CHASER).shakePermille());
    }
}
