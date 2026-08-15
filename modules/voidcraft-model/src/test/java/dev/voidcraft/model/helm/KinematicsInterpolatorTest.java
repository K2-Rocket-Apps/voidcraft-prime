package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Interpolation is presentation-only and identical for two clients given the same samples. */
class KinematicsInterpolatorTest {

    private static KinematicsSample sample(long sequence, WorldPoint position, Rotation orientation) {
        return new KinematicsSample(
                new ShipKey(1),
                new TickStamp(sequence),
                sequence,
                position,
                orientation,
                new WorldVector(1, 0, 0),
                WorldVector.ZERO);
    }

    @Test
    @DisplayName("two clients interpolate the same midpoint from the same pair of samples")
    void twoClientsMatch() {
        KinematicsSample from = sample(1, new WorldPoint(0, 0, 0), Rotation.IDENTITY);
        KinematicsSample to = sample(2, new WorldPoint(10, 0, 0), Rotation.IDENTITY);
        PresentedPose a = KinematicsInterpolator.interpolate(from, to, 0.5);
        PresentedPose b = KinematicsInterpolator.interpolate(from, to, 0.5);
        assertEquals(a, b);
        assertEquals(5.0, a.position().x(), 1e-12);
        assertFalse(a.reconciled());
    }

    @Test
    @DisplayName("nlerp takes the short arc when samples sit on opposite hemispheres")
    void nlerpShortArc() {
        Rotation from = Rotation.IDENTITY;
        Rotation opposite = new Rotation(0, 0, 0, -1);
        KinematicsSample a = sample(1, WorldPoint.ORIGIN, from);
        KinematicsSample b = sample(2, WorldPoint.ORIGIN, opposite);
        PresentedPose mid = KinematicsInterpolator.interpolate(a, b, 0.5);
        assertEquals(1.0, Math.abs(mid.orientation().w()), 1e-9);
    }

    @Test
    @DisplayName("reconciliation snaps a far pose and does not invent a closer one")
    void reconcileSnapsFarError() {
        KinematicsSample server = sample(3, new WorldPoint(0, 0, 0), Rotation.IDENTITY);
        PresentedPose drifted = new PresentedPose(
                new ShipKey(1),
                new WorldPoint(10, 0, 0),
                Rotation.IDENTITY,
                WorldVector.ZERO,
                WorldVector.ZERO,
                false);
        PresentedPose snapped = PresentationReconciler.reconcile(drifted, server, 2.0);
        assertTrue(snapped.reconciled());
        assertEquals(0.0, snapped.position().x(), 1e-12);
        PresentedPose close = PresentationReconciler.reconcile(
                new PresentedPose(
                        new ShipKey(1), new WorldPoint(1, 0, 0), Rotation.IDENTITY,
                        WorldVector.ZERO, WorldVector.ZERO, false),
                server,
                2.0);
        assertFalse(close.reconciled());
        assertEquals(1.0, close.position().x(), 1e-12);

        double halfAngle = 0.3;
        Rotation yawed = Rotation.normalized(0, Math.sin(halfAngle), 0, Math.cos(halfAngle));
        PresentedPose orientationDrift = PresentationReconciler.reconcile(
                new PresentedPose(
                        new ShipKey(1), WorldPoint.ORIGIN, yawed,
                        WorldVector.ZERO, WorldVector.ZERO, false),
                sample(4, WorldPoint.ORIGIN, Rotation.IDENTITY),
                2.0);
        assertTrue(orientationDrift.reconciled(), "orientation error ~0.6 rad must snap");

        KinematicsSample rest = new KinematicsSample(
                new ShipKey(1),
                new TickStamp(5),
                5L,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                WorldVector.ZERO,
                WorldVector.ZERO);
        PresentedPose velocityDrift = PresentationReconciler.reconcile(
                new PresentedPose(
                        new ShipKey(1), WorldPoint.ORIGIN, Rotation.IDENTITY,
                        new WorldVector(9, 0, 0), WorldVector.ZERO, false),
                rest,
                2.0);
        assertTrue(velocityDrift.reconciled(), "linear-velocity error of 9 m/s must snap");
    }
}
