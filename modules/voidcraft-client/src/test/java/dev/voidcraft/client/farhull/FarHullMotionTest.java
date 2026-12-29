package dev.voidcraft.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: a far hull moves smoothly between the server's sparse updates.
 *
 * <p>Red without {@link FarHullMotion}: a hull would stand still between updates, up to two seconds apart, and then
 * jump; red without the blend a correction would be a visible step; red without the DISCONTINUOUS rule a warp arrival
 * would be drawn sliding across kilometres.
 */
class FarHullMotionTest {

    static FarHullEntry.Update update(double x, double vx, int flags) {
        return new FarHullEntry.Update(1, 1, 1, new WorldPoint(x, 64, 0), new ModelPoint(0, 0, 0), Rotation.IDENTITY,
                new WorldVector(vx, 0, 0), WorldVector.ZERO, 40f, flags);
    }

    @Test
    void sheIsCarriedForwardByHerVelocityForTwoSecondsAtMost() {
        FarHullMotion motion = new FarHullMotion();
        motion.accept(update(1000, 100, 0), 10.0);
        assertEquals(1000, motion.at(10.0).worldAnchor().x(), 1e-9);
        assertEquals(1050, motion.at(10.5).worldAnchor().x(), 1e-9);
        assertEquals(1200, motion.at(14.0).worldAnchor().x(), 1e-9, "carried forward two seconds, no further");
        assertTrue(motion.fresh(15.9));
        assertFalse(motion.fresh(16.1), "after six seconds with nothing she is not drawn");
    }

    @Test
    void aCorrectionIsBlendedOutNotJumped() {
        FarHullMotion motion = new FarHullMotion();
        motion.accept(update(1000, 100, 0), 0.0);
        double shown = motion.at(1.0).worldAnchor().x(); // 1100
        motion.accept(update(1110, 100, 0), 1.0); // she is 10 m further on than predicted
        assertEquals(shown, motion.at(1.0).worldAnchor().x(), 1e-9, "no step at the instant the update arrives");
        double mid = motion.at(1.15).worldAnchor().x();
        assertTrue(mid > 1100 + 15 && mid < 1110 + 15, "half way through the blend she is between: " + mid);
        assertEquals(1110 + 40, motion.at(1.4).worldAnchor().x(), 1e-9, "after the blend she is where the server says");
    }

    @Test
    void aDiscontinuousUpdateIsTakenAsItIs() {
        FarHullMotion motion = new FarHullMotion();
        motion.accept(update(1000, 0, 0), 0.0);
        motion.accept(update(9000, 0, FarHullEntry.DISCONTINUOUS), 1.0);
        assertEquals(9000, motion.at(1.0).worldAnchor().x(), 1e-9, "a warp arrival is not drawn sliding");
    }

    @Test
    void aCorrectionLargerThanTheHullIsNotSmoothed() {
        FarHullMotion motion = new FarHullMotion();
        motion.accept(update(1000, 0, 0), 0.0);
        motion.accept(update(1500, 0, 0), 1.0);
        assertEquals(1500, motion.at(1.0).worldAnchor().x(), 1e-9);
    }

    @Test
    void sheTurnsAtHerAngularVelocity() {
        FarHullMotion motion = new FarHullMotion();
        motion.accept(new FarHullEntry.Update(1, 1, 1, new WorldPoint(0, 0, 0), new ModelPoint(0, 0, 0),
                Rotation.IDENTITY, WorldVector.ZERO, new WorldVector(0, Math.PI / 2, 0), 40f, 0), 0.0);
        Rotation quarter = motion.at(1.0).rotation();
        Rotation expected = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);
        double dot = Math.abs(quarter.x() * expected.x() + quarter.y() * expected.y() + quarter.z() * expected.z()
                + quarter.w() * expected.w());
        assertEquals(1, dot, 1e-9, "a quarter turn about +y after one second");
    }

    @Test
    void slerpEndsAtItsEnds() {
        Rotation a = Rotation.IDENTITY;
        Rotation b = Rotation.ofAxisAngle(1, 0, 0, 1.0);
        assertEquals(1, FarHullMotion.slerp(a, b, 0).w(), 1e-12);
        Rotation end = FarHullMotion.slerp(a, b, 1);
        assertEquals(b.x(), end.x(), 1e-9);
        assertEquals(b.w(), end.w(), 1e-9);
    }
}
