package dev.voidcraft.client.personal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.personal.WeaponMotion.Drive;
import dev.voidcraft.client.personal.WeaponMotion.Feel;
import org.junit.jupiter.api.Test;

/** Changing what is in the hand between two ticks, as the mouse wheel does, never shows a weapon where it was not. */
class HeldWeaponTest {

    private static final String PISTOL = "pistol";
    private static final String RIFLE = "rifle";
    private static final Drive STANDING = new Drive(0, true, 0, 0, false, false, false, false, false, false, false, 0,
            0, 0);

    private static double raised(HeldWeapon held, double moment) {
        return held.motion().sample(moment, 0, 0, 1, 1).raise();
    }

    @Test
    void aWeaponSeenForTheFirstTimeIsAlreadyUp() {
        HeldWeapon held = new HeldWeapon(RIFLE, Feel.RIFLE);
        assertTrue(held.inHand());
        assertEquals(1.0, raised(held, 0.3), 0.0);
    }

    @Test
    void aWeaponDrawnBetweenTwoTicksStartsFromBelowInThatFrame() {
        HeldWeapon held = new HeldWeapon(null, null);
        held.tick(null);
        assertNull(held.motion());
        assertTrue(held.follow(PISTOL, Feel.PISTOL, 0.4));
        assertEquals(0.0, raised(held, 0.4), 0.0, "the frame it came to hand");
        double before = 0.0;
        for (int t = 0; t < 20; t++) {
            for (double moment = t == 0 ? 0.45 : 0.0; moment < 1.0; moment += 0.05) {
                double now = raised(held, moment);
                assertTrue(now >= before && now - before < 0.02, "rises without a jump: " + before + " to " + now);
                before = now;
            }
            held.tick(STANDING);
        }
        assertEquals(1.0, before, 0.01);
    }

    @Test
    void oneWeaponForAnotherComesUpWithItsOwnMotion() {
        HeldWeapon held = new HeldWeapon(PISTOL, Feel.PISTOL);
        held.tick(STANDING);
        WeaponMotion old = held.motion();
        assertFalse(held.holds(RIFLE), "until it is told, it does not know");
        assertTrue(held.follow(RIFLE, Feel.RIFLE, 0.5));
        assertTrue(held.holds(RIFLE));
        assertEquals(Feel.RIFLE, held.motion().feel());
        assertTrue(old != held.motion());
        assertEquals(0.0, raised(held, 0.5), 0.0);
    }

    @Test
    void aWeaponPutAwayGoesDownFromWhereItWasAndIsGone() {
        HeldWeapon held = new HeldWeapon(RIFLE, Feel.RIFLE);
        held.tick(STANDING);
        assertFalse(held.follow(null, null, 0.7));
        assertTrue(held.lowering() && !held.inHand());
        assertEquals(1.0, raised(held, 0.7), 1e-9, "the frame it left the hand");
        double before = 1.0;
        for (int t = 0; t < 5; t++) {
            held.tick(null);
            assertTrue(raised(held, 0.0) < before, "going down");
            before = raised(held, 0.0);
        }
        assertTrue(before < 0.05, "out of sight before it is gone: " + before);
        held.tick(null);
        assertFalse(held.lowering());
        assertNull(held.motion());
    }

    @Test
    void changingOnesMindBringsTheSameWeaponBackFromWhereItGotTo() {
        HeldWeapon held = new HeldWeapon(RIFLE, Feel.RIFLE);
        held.tick(STANDING);
        WeaponMotion motion = held.motion();
        held.follow(null, null, 0.2);
        held.tick(null);
        double low = raised(held, 0.6);
        assertTrue(low < 0.9 && low > 0.1);
        assertFalse(held.follow(RIFLE, Feel.RIFLE, 0.6), "it never left the screen");
        assertSame(motion, held.motion());
        assertEquals(low, raised(held, 0.6), 1e-9);
        for (int t = 0; t < 20; t++) {
            held.tick(STANDING);
        }
        assertEquals(1.0, raised(held, 0.0), 1e-9);
    }
}
