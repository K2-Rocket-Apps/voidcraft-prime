package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link TractorDockMath}: a DOCK beam's rest point that walks to the dock, its hold spring on the craft's
 * reference point, and its rate-limited alignment torque (ADR-0081 D3).
 */
class TractorDockMathTest {

    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;
    private static final ModelPoint EMITTER = new ModelPoint(0.5, 1.5, 3.5);
    private static final ModelPoint CENTRE = new ModelPoint(0.5, 0.5, 0.5);
    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final double MASS = 20_000.0;

    @Test
    @DisplayName("the rotation between two frames is exact: none, a quarter turn about up, and a half turn")
    void rotationBetweenFrames() {
        WorldVector z = new WorldVector(0, 0, 1);
        WorldVector y = new WorldVector(0, 1, 0);
        assertEquals(0.0, TractorDockMath.rotationBetween(z, y, z, y).angle(), 1e-12);
        TractorDockMath.Alignment quarter = TractorDockMath.rotationBetween(z, y, new WorldVector(1, 0, 0), y);
        assertEquals(Math.PI / 2, quarter.angle(), 1e-9);
        assertEquals(Math.PI / 2, quarter.error().y(), 1e-9, "+Z onto +X is a positive turn about +Y");
        assertEquals(0.0, Math.hypot(quarter.error().x(), quarter.error().z()), 1e-9);
        TractorDockMath.Alignment half = TractorDockMath.rotationBetween(z, y, new WorldVector(0, 0, -1), y);
        assertEquals(Math.PI, half.angle(), 1e-9);
        assertEquals(Math.PI, Math.abs(half.error().y()), 1e-9, "a half turn about up keeps up");
        double tilt = Math.toRadians(20);
        TractorDockMath.Alignment rolled = TractorDockMath.rotationBetween(z, y, z,
                new WorldVector(-Math.sin(tilt), Math.cos(tilt), 0));
        assertEquals(tilt, rolled.angle(), 1e-9);
        assertEquals(tilt, rolled.error().z(), 1e-9, "rolling up toward -X is a positive turn about +Z");
    }

    @Test
    @DisplayName("the rest point walks to the dock one tick's approach at a time, waits for a lagging craft,"
            + " and lands on it exactly")
    void theRestPointWalksToTheDock() {
        ModelPoint dock = new ModelPoint(0, 0, 10);
        ModelPoint rest = TractorDockMath.advance(ModelPoint.ORIGIN, dock, 0.0, BEHAVIOUR);
        assertEquals(BEHAVIOUR.dockApproachMetresPerTick(), rest.z(), 1e-12);
        assertSame(ModelPoint.ORIGIN, TractorDockMath.advance(ModelPoint.ORIGIN, dock,
                BEHAVIOUR.dockLeadMetres() + 0.01, BEHAVIOUR), "a craft lagging past the lead holds the rest point");
        ModelPoint near = new ModelPoint(0, 0, 10 - BEHAVIOUR.dockApproachMetresPerTick() / 2);
        assertSame(dock, TractorDockMath.advance(near, dock, 0.0, BEHAVIOUR));
        assertSame(dock, TractorDockMath.advance(dock, dock, 0.0, BEHAVIOUR));
        assertEquals(0.05, BEHAVIOUR.dockApproachMetresPerTick(), 1e-12, "1 m/s, a twentieth a tick");
    }

    @Test
    @DisplayName("position: the hold's spring on the craft's reference point, equal and opposite")
    void thePositionSpringIsTheHolds() {
        TractorSpringMath.Body source = still(frame(0, 0, 0, 0.0));
        TractorSpringMath.Body target = still(frame(0, 0, 13, 0.0));
        ModelPoint rest = new ModelPoint(0.5, 0.5, 12.5);
        TractorDockMath.Result result = TractorDockMath.solve(source, target, link(rest), WorldVector.ZERO, 1e12,
                BEHAVIOUR);
        assertTrue(result.finite());
        WorldVector error = result.spring().error();
        assertEquals(1.0, error.z(), 1e-9, "the reference at world z 13.5 against the rest point at 12.5");
        double mu = result.spring().effectiveMass();
        assertEquals(-mu * BEHAVIOUR.omega() * BEHAVIOUR.omega() * error.z(), result.spring().unclampedForce().z(),
                1e-6);
        ModelVector sum = result.spring().onSource().forceNewtons().plus(result.spring().onTarget().forceNewtons());
        assertEquals(0.0, sum.length(), 1e-6, "linear momentum is conserved");
        assertEquals(0.0, result.attitudeErrorRadians(), 1e-12);
    }

    @Test
    @DisplayName("position: the force goes through the craft's centre of mass, so a reference point on her belly is"
            + " led without the pull turning her")
    void thePositionForceDoesNotTurnTheCraft() {
        TractorSpringMath.Body source = still(frame(0, 0, 0, 0.0));
        TractorSpringMath.Body target = still(frame(0, 0, 13, 0.0));
        // Her reference two metres below her centre of mass, as a hangar craft's hull origin is on her belly,
        // and two metres beyond the rest point, as a craft being led in is.
        ModelPoint belly = new ModelPoint(0.5, -1.5, 0.5);
        ModelPoint rest = new ModelPoint(0.5, -1.5, 11.5);
        TractorDockMath.Result result = TractorDockMath.solve(source, target,
                new TractorDockMath.Link(EMITTER, rest, rest, FORWARD, UP, belly, FORWARD, UP), WorldVector.ZERO,
                1e12, BEHAVIOUR);
        assertEquals(2.0, result.spring().error().z(), 1e-9);
        double pull = result.spring().onTarget().forceNewtons().length();
        assertTrue(pull > 0.0, "she is pulled");
        // Applied at her belly this pull would pitch her by 2 m times itself; through her centre it does not.
        assertEquals(0.0, result.spring().onTarget().torqueNewtonMetres().length(), 1e-9 * pull,
                "aligned, the only torque on her is the attitude loop's, and that is none");
        assertEquals(TractorSpringMath.effectiveMass(source, EMITTER, target, CENTRE),
                result.spring().effectiveMass(), 1e-6, "the spring sees her mass where the force is applied");
    }

    @Test
    @DisplayName("attitude: a small error is a rotational spring I·ω²·θ on the pair's effective inertia")
    void aSmallTurnIsARotationalSpring() {
        double yaw = Math.toRadians(4);
        TractorSpringMath.Body source = still(frame(0, 0, 0, 0.0));
        TractorSpringMath.Body target = still(frame(0, 0, 13, yaw));
        TractorDockMath.Result result = TractorDockMath.solve(source, target, link(new ModelPoint(0.5, 0.5, 13.5)),
                WorldVector.ZERO, 1e12, BEHAVIOUR);
        assertEquals(yaw, result.attitudeErrorRadians(), 1e-9);
        double inertia = 1.0 / (1.0 / (MASS * 50) + 1.0 / (MASS * 50));
        assertEquals(-inertia * BEHAVIOUR.omega() * BEHAVIOUR.omega() * yaw, result.spring().torque().y(), 1e-3,
                "turned +4 degrees about up, it is turned back");
        assertEquals(0.0, Math.hypot(result.spring().torque().x(), result.spring().torque().z()), 1e-9);
    }

    @Test
    @DisplayName("attitude: a large error asks for no more than the dock's turn rate")
    void aLargeTurnIsRateLimited() {
        TractorSpringMath.Body source = still(frame(0, 0, 0, 0.0));
        TractorSpringMath.Body target = still(frame(0, 0, 13, Math.PI * 0.9));
        TractorDockMath.Result result = TractorDockMath.solve(source, target, link(new ModelPoint(0.5, 0.5, 13.5)),
                WorldVector.ZERO, 1e12, BEHAVIOUR);
        double inertia = 1.0 / (1.0 / (MASS * 50) + 1.0 / (MASS * 50));
        assertEquals(
                2.0 * BEHAVIOUR.dampingRatio() * BEHAVIOUR.omega() * inertia * BEHAVIOUR.dockTurnRadiansPerSecond(),
                result.spring().torque().length(), 1e-3);
        // Spinning already at the limit toward the dock, nothing more is asked.
        TractorSpringMath.Body spinning = TractorBodies.body(frame(0, 0, 13, Math.PI * 0.9), MASS, CENTRE,
                TractorBodies.diagonal(MASS * 50), WorldVector.ZERO,
                new WorldVector(0, -BEHAVIOUR.dockTurnRadiansPerSecond(), 0));
        TractorDockMath.Result coasting = TractorDockMath.solve(source, spinning,
                link(new ModelPoint(0.5, 0.5, 13.5)), WorldVector.ZERO, 1e12, BEHAVIOUR);
        assertEquals(0.0, coasting.spring().torque().length(), 1e-3);
    }

    @Test
    @DisplayName("DOCKED only with the rest point at the dock and the craft inside every tolerance")
    void dockedNeedsEveryTolerance() {
        TractorSpringMath.Body source = still(frame(0, 0, 0, 0.0));
        ModelPoint dock = new ModelPoint(0.5, 0.5, 13.5);
        TractorDockMath.Result there = TractorDockMath.solve(source, still(frame(0, 0, 13.2, Math.toRadians(2))),
                link(dock), WorldVector.ZERO, 1e12, BEHAVIOUR);
        assertTrue(there.docked(true, BEHAVIOUR));
        assertFalse(there.docked(false, BEHAVIOUR), "not while the rest point is still on its way");
        TractorDockMath.Result turned = TractorDockMath.solve(source, still(frame(0, 0, 13, Math.toRadians(6))),
                link(dock), WorldVector.ZERO, 1e12, BEHAVIOUR);
        assertFalse(turned.docked(true, BEHAVIOUR), "6 degrees off the dock's heading");
        TractorSpringMath.Body moving = TractorBodies.body(frame(0, 0, 13, 0.0), MASS, CENTRE,
                TractorBodies.diagonal(MASS * 50), new WorldVector(0.3, 0, 0), WorldVector.ZERO);
        assertFalse(TractorDockMath.solve(source, moving, link(dock), WorldVector.ZERO, 1e12, BEHAVIOUR)
                .docked(true, BEHAVIOUR), "still moving at 0.3 m/s");
        TractorDockMath.Result far = TractorDockMath.solve(source, still(frame(0, 0, 14, 0.0)), link(dock),
                WorldVector.ZERO, 1e12, BEHAVIOUR);
        assertFalse(far.docked(true, BEHAVIOUR), "a metre off the dock point");
    }

    @Test
    @DisplayName("a link's axes must be perpendicular unit vectors")
    void theLinkRefusesABadFrame() {
        assertThrows(IllegalArgumentException.class, () -> new TractorDockMath.Link(EMITTER, CENTRE, CENTRE,
                new ModelVector(0, 0, 2), UP, CENTRE, FORWARD, UP));
        assertThrows(IllegalArgumentException.class, () -> new TractorDockMath.Link(EMITTER, CENTRE, CENTRE,
                FORWARD, UP, CENTRE, FORWARD, FORWARD));
    }

    /** A link whose dock is the rest given, the craft's reference its own centre, all axes aligned. */
    private static TractorDockMath.Link link(ModelPoint rest) {
        return new TractorDockMath.Link(EMITTER, rest, rest, FORWARD, UP, CENTRE, FORWARD, UP);
    }

    private static TractorSpringMath.Body still(ShipFrame frame) {
        return TractorBodies.still(frame, MASS, CENTRE, TractorBodies.diagonal(MASS * 50));
    }

    private static ShipFrame frame(double x, double y, double z, double yawRadians) {
        return TractorBodies.frame(new WorldPoint(x, 100 + y, z),
                yawRadians == 0.0 ? Rotation.IDENTITY : Rotation.ofAxisAngle(0, 1, 0, yawRadians));
    }
}
