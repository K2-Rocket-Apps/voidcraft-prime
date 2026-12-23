package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

/** The frames of a jump in which a client has the hull at one place and her pilot at another. */
class AcrossTheJumpTest {

    private static final long FRAME = 16_000_000L;
    /** Her bridge in the shipyard, and a pilot on it. */
    private static final Vector3dc PILOT = new Vector3d(-28_669_951.5, 130, 12_290_061.5);
    private static final Matrix4d AT_SOL = hull(600, 70, 40_051, 0);
    private static final Matrix4d IN_THE_BORE = hull(5_600_000.5, 128.5, 5_600_000.5, 135);

    private static Matrix4d hull(double x, double y, double z, double turned) {
        return new Matrix4d().translate(x, y, z).rotateY(Math.toRadians(turned))
                .translate(28_669_951.56, -132.37, -12_290_050.48);
    }

    private static Vector3d on(Matrix4d hull) {
        return hull.transformPosition(PILOT, new Vector3d());
    }

    /** How far from their place on her deck they are taken to be. */
    private static double off(AcrossTheJump jump, Matrix4d hull, Vector3dc viewer, long now) {
        return jump.place(hull, viewer, now).distance(on(hull));
    }

    @Test
    void thePilotStaysOnHerBridgeWhicheverOfTheTwoArrivesFirst() {
        for (boolean hullFirst : new boolean[] {true, false}) {
            AcrossTheJump jump = new AcrossTheJump();
            long now = 5;
            for (int i = 0; i < 3; i++) {
                assertEquals(0, off(jump, AT_SOL, on(AT_SOL), now += FRAME), 1e-5, "before the jump");
            }
            for (int i = 0; i < 6; i++) {
                double off = hullFirst ? off(jump, IN_THE_BORE, on(AT_SOL), now += FRAME)
                        : off(jump, AT_SOL, on(IN_THE_BORE), now += FRAME);
                assertEquals(0, off, 1e-5, "frame " + i + " of the jump, hull first " + hullFirst);
            }
            // The game draws a hull that has jumped from the one place to the other for the rest of that tick.
            Matrix4d between = AT_SOL.lerp(IN_THE_BORE, .4, new Matrix4d());
            assertEquals(0, off(jump, between, on(IN_THE_BORE), now += FRAME), 1e-5, "drawn half way");
            assertEquals(0, off(jump, IN_THE_BORE, on(IN_THE_BORE), now + FRAME), 1e-5, "after the jump");
        }
    }

    @Test
    void whoWalksIsWhereTheyWalkedTo() {
        AcrossTheJump jump = new AcrossTheJump();
        Vector3d viewer = on(AT_SOL);
        for (int i = 0; i < 50; i++) {
            viewer.add(0, 0, i == 20 ? 300 : .2);
            assertEquals(0, jump.place(AT_SOL, viewer, i * FRAME).distance(viewer), 1e-9);
        }
    }

    @Test
    void whoWasReallyLeftBehindIsLeftBehind() {
        AcrossTheJump jump = new AcrossTheJump();
        jump.place(AT_SOL, on(AT_SOL), 0);
        Vector3d here = on(AT_SOL);
        assertEquals(0, off(jump, IN_THE_BORE, here, AcrossTheJump.LONGEST - 1), 1e-5, "it may be the jump yet");
        assertEquals(0, jump.place(IN_THE_BORE, here, AcrossTheJump.LONGEST + 1).distance(here), 1e-9);
        assertEquals(0, jump.place(IN_THE_BORE, here, AcrossTheJump.LONGEST + 2).distance(here), 1e-9);
    }

    @Test
    void whoTheServerMovedWithHerIsShownOnHerDeckUntilTheyAreBackOnIt() {
        assertTrue(AcrossTheJump.stillStanding(AT_SOL, PILOT, on(IN_THE_BORE), FRAME), "placed before she came");
        assertTrue(AcrossTheJump.stillStanding(IN_THE_BORE, PILOT, on(AT_SOL), FRAME), "she came first");
        assertFalse(AcrossTheJump.stillStanding(IN_THE_BORE, PILOT, on(IN_THE_BORE), FRAME), "together again");
        assertFalse(AcrossTheJump.stillStanding(AT_SOL, PILOT, on(AT_SOL).add(40, 0, 0), FRAME), "a lift's ride");
        assertFalse(AcrossTheJump.stillStanding(AT_SOL, PILOT, on(IN_THE_BORE), AcrossTheJump.LONGEST + 1),
                "sent away for good");
    }

    @Test
    void whoTheServerMovedWithHerIsNotTakenBackAboardWhereSheWas() {
        assertFalse(AcrossTheJump.boards(AT_SOL, PILOT, on(IN_THE_BORE), FRAME), "she has not come yet");
        assertTrue(AcrossTheJump.boards(IN_THE_BORE, PILOT, on(IN_THE_BORE), 2 * FRAME), "she is here");
        assertTrue(AcrossTheJump.boards(AT_SOL, PILOT, on(AT_SOL).add(0, 30, 0), FRAME), "a lift's ride");
        assertTrue(AcrossTheJump.boards(AT_SOL, PILOT, on(IN_THE_BORE), AcrossTheJump.LONGEST + 1),
                "she is not coming: her field settles it");
    }
}
