package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** One point of damage must not throw a crew member off a deck: what the server's copy moves at is what they feel. */
class HeldCrewMotionTest {

    @Test
    void somebodyStandingIsAtRestOnHerDeckWhicheverWayUpSheIs() {
        for (int lean : new int[] {60, 90, 135, 180, 30, 0}) {
            Quaterniond attitude = new Quaterniond().rotateZ(Math.toRadians(lean));
            Vec3 motion = Vec3.ZERO;
            for (int tick = 0; tick < 200; tick++) {
                motion = HeldCrewMotion.after(motion, attitude);
            }
            Vector3d felt = inHerFrame(motion, attitude);
            assertEquals(0, Math.hypot(felt.x, felt.z), 1e-9, "thrown along the deck, leaning " + lean);
            assertEquals(-0.0784, felt.y, 1e-9, "thrown off or through the deck, leaning " + lean);
        }
    }

    @Test
    void theReachOfABlowIsVanillasAndItDiesAwayInHerFrame() {
        Quaterniond attitude = new Quaterniond().rotateX(Math.toRadians(180));
        Vec3 motion = inTheWorld(new Vector3d(0.4, 0.4, 0), attitude);
        double along = 0;
        double highest = 0;
        double height = 0;
        for (int tick = 0; tick < 60; tick++) {
            Vector3d felt = inHerFrame(motion, attitude);
            along += felt.x;
            height = Math.max(0, height + felt.y);
            highest = Math.max(highest, height);
            motion = HeldCrewMotion.after(motion, attitude);
        }
        assertEquals(1.13, highest, 0.05, "thrown up from her deck and back");
        assertTrue(along < 0.4 / (1 - 0.91), "goes no further than vanilla's drag allows, went " + along);
        assertEquals(0, inHerFrame(motion, attitude).x, 0.01);
    }

    private static Vector3d inHerFrame(Vec3 motion, Quaterniond attitude) {
        return attitude.transformInverse(new Vector3d(motion.x, motion.y, motion.z));
    }

    private static Vec3 inTheWorld(Vector3d motion, Quaterniond attitude) {
        Vector3d turned = attitude.transform(motion);
        return new Vec3(turned.x, turned.y, turned.z);
    }
}
