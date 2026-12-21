package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.contact.ShipContact;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.world.PhysLevel;

class VsOwnedResponseTest {
    private final VsContactFilters filters = new VsContactFilters();
    private final ShipHandle a = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
    private final ShipHandle b = new ShipHandle(new ShipKey(2), ShipEpoch.INITIAL);
    private final VsContactFilters.Pair pair = new VsContactFilters.Pair("space", 5, a, 9, b);
    private final VsContactFilters.Pair floor = new VsContactFilters.Pair("space", 5, a, 0, null);
    private final Vector3d impulse = new Vector3d(0, 4, 0);
    private final Vector3d moment = new Vector3d(0, 0, 8);
    private final List<Vector3d> forces = new ArrayList<>();
    private final List<Vector3d> torques = new ArrayList<>();
    private boolean missing;
    private final Vector3d firstScale = new Vector3d(1);
    private final Vector3d secondScale = new Vector3d(1);
    private int disables;
    private final Vector3d targetVelocity = new Vector3d();

    private PhysShip body(long id) {
        var position = new Vector3d(id, 0, 0);
        var transform = Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ShipTransform.class}, (obj, method, args) -> switch (method.getName()) {
                    case "getPosition" -> position;
                    case "getScaling" -> id == 5 ? firstScale : secondScale;
                    case "getPositionInModel" -> new Vector3d();
                    case "getRotation" -> new Quaterniond();
                    default -> throw new AssertionError(method.getName());
                });
        return (PhysShip) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{PhysShip.class}, (obj, method, args) -> switch (method.getName()) {
                    case "getId" -> id;
                    case "getAngularVelocity" -> new Vector3d(0, 0, 1);
                    case "getMass" -> 10.0;
                    case "getMomentOfInertia" -> new Matrix3d().scaling(100);
                    case "isStatic" -> false;
                    case "getTransform" -> transform;
                    case "getVelocity" -> id == 5 ? new Vector3d() : targetVelocity;
                    case "applyWorldForce" -> {
                        assertEquals(position, args[1]);
                        forces.add(new Vector3d((Vector3dc) args[0]));
                        yield null;
                    }
                    case "applyWorldTorque" -> {
                        torques.add(new Vector3d((Vector3dc) args[0]));
                        yield null;
                    }
                    default -> throw new AssertionError(method.getName());
                });
    }

    private final PhysLevel level = (PhysLevel) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PhysLevel.class}, (obj, method, args) -> switch (method.getName()) {
                case "getDimension" -> "space";
                case "disableCollisionBetween" -> { disables++; yield true; }
                case "enableCollisionBetween" -> true;
                case "getShipById" -> {
                    long id = (Long) args[0];
                    assertTrue(id == 5 || id == 9);
                    yield missing && id == 9 ? null : body(id);
                }
                default -> throw new AssertionError(method.getName());
            });

    @Test
    void unsupportedScaleMustStayNativeEvenWhenTheOtherHullMatches() {
        firstScale.set(2);
        assertFalse(filters.acquireIsolated(level, floor, 1, .2));
        firstScale.set(1);
        secondScale.y = 1.1;
        assertFalse(filters.acquireIsolated(level, pair, 2, .2));
        secondScale.y = Double.NaN;
        assertFalse(filters.acquireIsolated(level, pair, 3, .2));
        assertEquals(0, disables);
    }

    @Test
    void changedScaleAfterAcquisitionCannotDeliverOneSidedForces() {
        assertTrue(filters.acquireIsolated(level, pair, 1, .2));
        secondScale.z = .5;
        assertFalse(filters.react(level, pair, 2, .02, impulse, moment, new Vector3d(moment).negate()));
        assertTrue(forces.isEmpty());
        assertTrue(torques.isEmpty());
    }

    @Test
    void lateDrainInOneDimensionDoesNotCancelAnIndependentContactOrReopenASpentStep() {
        var ground = new VsContactFilters.Pair("earth", 17, new ShipHandle(new ShipKey(3), ShipEpoch.INITIAL),
                0, null);
        var earth = (PhysLevel) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{PhysLevel.class}, (obj, method, args) -> switch (method.getName()) {
                    case "getDimension" -> "earth";
                    case "disableCollisionBetween", "enableCollisionBetween" -> true;
                    case "getShipById" -> body((Long) args[0]);
                    default -> throw new AssertionError(method.getName());
                });
        assertTrue(filters.acquireIsolated(level, floor, 2264, .1));
        assertTrue(filters.acquireIsolated(earth, ground, 2268, .1));
        // The later dimension can drain first in the same batch.
        assertTrue(filters.react(earth, ground, 2268, .02, impulse, moment, null));
        assertTrue(filters.react(level, floor, 2264, .02, impulse, moment, null));
        assertFalse(filters.react(level, floor, 2264, .02, impulse, moment, null));
        assertTrue(filters.release(earth, ground, .2, true));
        assertFalse(filters.acquireIsolated(earth, ground, 2268, .1));
        assertTrue(filters.acquireIsolated(earth, ground, 2273, .1));
        assertTrue(filters.react(earth, ground, 2273, .02, impulse, moment, null));
        assertFalse(filters.react(level, floor, 2263, .02, impulse, moment, null));
        assertEquals(3, forces.size());
        assertEquals(3, torques.size());
    }

    @Test
    void adapterSubmitsTheReviewedSolverPairOnceInHostOrder() {
        assertTrue(filters.acquire(level, pair, .1));
        var target = new ShipContact.Survivor(10, 100, new Vector3d(), new Vector3d(),
                new Quaterniond(), new Vector3d());
        var hull = new ShipContact.Survivor(8, 50, new Vector3d(1, 0, 0), new Vector3d(),
                new Quaterniond(), new Vector3d());
        var response = filters.response(pair, 6, .02, 9, 5).bind(level);
        var proposal = new ShipContact.Proposal(new Vector3d(0, -4, 0), new Vector3d(0, 0, 8),
                new Vector3d(0, 0, -4), new Vector3d(), target, hull);
        assertFalse(response.submit());
        assertTrue(response.review(proposal));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        assertTrue(response.submit());
        assertFalse(response.submit());
        assertEquals(2, forces.size());
        assertEquals(-710, forces.get(0).y, 1e-9);
        assertEquals(200, forces.get(1).y, 1e-9);
        assertEquals(-400, torques.get(0).z, 1e-9);
        assertEquals(-400, torques.get(1).z, 1e-9);
    }

    @Test
    void reversedSolverOrderMapsEachSurvivorOnceWithoutChangingTheProposal() {
        assertTrue(filters.acquire(level, pair, .1));
        var target = new VsSurvivor(10, 100, new Vector3d(), new Vector3d(), new Quaterniond(), new Vector3d());
        var origin = new Vector3d(1, 0, 0);
        var hull = new VsSurvivor(8, 50, origin, new Vector3d(), new Quaterniond(), new Vector3d());
        var backward = new Vector3d(0, -4, 0);
        var left = new Vector3d(0, 0, 8);
        var right = new Vector3d(0, 0, -4);
        var relative = new Vector3d();
        var response = filters.response(pair, 6, .02, 9, 5);
        assertFalse(filters.response(pair, 6, .02, 9, 8)
                .review(level, backward, left, right, relative, target, hull));
        assertFalse(response.submit(level));
        assertTrue(response.review(level, backward, left, right, relative, target, hull));
        assertFalse(response.review(level, backward, left, moment, relative, target, hull));
        assertFalse(response.submit(level));
        assertTrue(response.review(level, backward, left, right, relative, target, hull));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        assertEquals(-4, backward.y);
        assertEquals(8, left.z);
        assertEquals(-4, right.z);
        // The solver reuses all its mutable vectors for the next trial.
        backward.zero();
        left.zero();
        right.zero();
        relative.x = 100;
        origin.zero();
        assertTrue(response.submit(level));
        assertFalse(response.submit(level));
        assertEquals(2, forces.size());
        assertEquals(-710, forces.get(0).y, 1e-9);
        assertEquals(200, forces.get(1).y, 1e-9);
        assertEquals(-400, torques.get(0).z, 1e-9);
        assertEquals(-400, torques.get(1).z, 1e-9);
    }

    @Test
    void rotatingOffsetPreservesFreeVelocityWhenContactUnloads() {
        var end = new Quaterniond().rotateZ(Math.PI / 2);
        var offset = new Vector3d(1, 0, 0);
        var hull = new VsSurvivor(8, 50, offset, offset, end, new Vector3d(0, 0, 1));
        var result = hull.map(body(5), new Vector3d(), new Vector3d(), 50);
        assertEquals(500, result.force().x, 1e-9);
        assertEquals(500, result.force().y, 1e-9);
        assertEquals(0, result.torque().length());
        assertEquals(new Vector3d(1, 0, 0), offset);
    }

    @Test
    void nativeMassLagRequiresOneMappedResponsePerSurvivingCentre() {
        assertTrue(filters.acquire(level, pair, .1));
        var target = new VsSurvivor(10, 100, new Vector3d(), new Vector3d(), new Quaterniond(), new Vector3d());
        var hull = new VsSurvivor(8, 50, new Vector3d(1, 0, 0), new Vector3d(), new Quaterniond(), new Vector3d());
        var aMoment = new Vector3d(0, 0, 4);
        var bMoment = new Vector3d(0, 0, -8);
        var relative = new Vector3d();
        // Balance at the old centres would incorrectly accept this 4 N m s error.
        assertFalse(filters.reactSurvivors(level, pair, 6, .02, impulse, moment, bMoment, relative, hull, target));
        var invalid = new VsSurvivor(11, 100, new Vector3d(), new Vector3d(), new Quaterniond(), new Vector3d());
        assertFalse(filters.reactSurvivors(level, pair, 6, .02, impulse, aMoment, bMoment, relative, hull, invalid));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        assertFalse(filters.canReactSurvivors(level, pair, 6, .02, impulse, moment, bMoment, relative, hull, target));
        assertTrue(filters.canReactSurvivors(level, pair, 6, .02, impulse, aMoment, bMoment, relative, hull, target));
        assertTrue(filters.canReactSurvivors(level, pair, 6, .02, impulse, aMoment, bMoment, relative, hull, target));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        missing = true;
        assertFalse(filters.reactSurvivors(level, pair, 6, .02, impulse, aMoment, bMoment, relative, hull, target));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        missing = false;
        assertTrue(filters.reactSurvivors(level, pair, 6, .02, impulse, aMoment, bMoment, relative, hull, target));
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, bMoment));
        assertEquals(2, forces.size());
        // On the old 10 kg host the velocity change is -4/8 + 4/50 - 1.
        assertEquals(-710, forces.get(0).y, 1e-9);
        assertEquals(200, forces.get(1).y, 1e-9);
        assertEquals(-400, torques.get(0).z, 1e-9);
        assertEquals(-400, torques.get(1).z, 1e-9);
    }

    @Test
    void forecastMustIncludePropulsionInOrbitalMotion() {
        assertTrue(filters.acquire(level, pair, .1));
        targetVelocity.set(95, 0, 0);
        var predicted = new Vector3d(100, 0, 0);
        var other = new Vector3d(0, 0, -11.8);
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, other));
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, other, new Vector3d(Double.NaN)));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        assertTrue(filters.react(level, pair, 6, .02, impulse, moment, other, predicted));
        assertEquals(2, forces.size());
        assertEquals(100, predicted.x);
    }

    @Test
    void offAxisMovingContactBalancesAboutTheIntegratedCentre() {
        assertTrue(filters.acquire(level, pair, .1));
        targetVelocity.set(100, 0, 0);
        var other = new Vector3d(moment).negate();
        // Over 20 ms the free centre advances 2 m. The host integrates 20
        // semi-implicit substeps, so the orbital arm includes 0.95 m of drift.
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, other));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        other.z -= 3.8;
        assertTrue(filters.react(level, pair, 6, .02, impulse, moment, other));
        assertEquals(2, forces.size());
        assertEquals(100, targetVelocity.x);
    }

    @Test
    void verifyBothEndsBeforeSendingEitherHalfOfOneImpulse() {
        var other = new Vector3d(moment).negate();
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, other));
        assertTrue(filters.acquire(level, pair, .1));
        missing = true;
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, other));
        missing = false;
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, moment));
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, null));
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, new Vector3d(Double.NaN)));
        assertFalse(filters.react(level, pair, 6, Double.MIN_VALUE, impulse, moment, other));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        assertTrue(filters.react(level, pair, 6, .02, impulse, moment, other));
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, other));
        assertFalse(filters.react(level, pair, 5, .02, impulse, moment, other));
        assertEquals(List.of(new Vector3d(0, -200, 0), new Vector3d(0, 200, 0)),
                forces.stream().map(v -> v.add(0, 0, 0)).toList());
        assertEquals(List.of(new Vector3d(0, 0, -400), new Vector3d(0, 0, -400)),
                torques.stream().map(v -> v.add(0, 0, 0)).toList());
        assertEquals(new Vector3d(0, 4, 0), impulse);
    }

    @Test
    void isolatedEntryMustBeAbleToRespondBeforeDisablingTheHost() {
        missing = true;
        assertFalse(filters.acquireIsolated(level, pair, 6, .1));
        assertTrue(filters.empty());
        missing = false;
        assertTrue(filters.acquireIsolated(level, floor, 6, .1));
        assertFalse(filters.acquireIsolated(level, pair, 6, .1));
        assertFalse(filters.owns(pair));
        var secondFloor = new VsContactFilters.Pair("space", 9, b, 0, null);
        assertTrue(filters.acquireIsolated(level, secondFloor, 6, .1));
        assertTrue(filters.release(level, secondFloor, .2, true));
        assertTrue(filters.react(level, floor, 6, .02, impulse, moment, null));
        assertTrue(filters.release(level, floor, .2, true));
        assertFalse(filters.acquireIsolated(level, pair, 6, .1));
        assertFalse(filters.acquireIsolated(level, pair, 5, .1));
        assertTrue(filters.empty());
        assertTrue(filters.acquireIsolated(level, pair, 7, .1));
    }

    @Test
    void releaseAndReacquisitionCannotSpendTheSameBodyTwice() {
        assertTrue(filters.acquire(level, floor, 1));
        assertTrue(filters.acquire(level, pair, 1));
        assertFalse(filters.react(level, floor, 6, .02, impulse, moment, null));
        assertTrue(filters.release(level, pair, .2, true));
        assertTrue(filters.react(level, floor, 6, .02, impulse, moment, null));
        assertTrue(filters.release(level, floor, .2, true));
        assertTrue(filters.acquire(level, pair, 1));
        var other = new Vector3d(moment).negate();
        assertFalse(filters.react(level, pair, 6, .02, impulse, moment, other));
        assertEquals(1, forces.size());
        assertTrue(filters.react(level, pair, 7, .02, impulse, moment, other));
    }

    @Test
    void groundImpulseActsOnceOnTheRemainingHullEvenBeforeNativeMassCatchesUp() {
        var hull = new VsSurvivor(8, 50, new Vector3d(), new Vector3d(), new Quaterniond(), new Vector3d());
        var wrong = new VsSurvivor(11, 50, new Vector3d(), new Vector3d(), new Quaterniond(), new Vector3d());
        assertFalse(filters.canReactGround(level, floor, 6, .02, impulse, moment, hull));
        assertTrue(filters.acquire(level, floor, .5));
        assertFalse(filters.reactGround(level, pair, 6, .02, impulse, moment, hull));
        assertFalse(filters.reactGround(level, floor, 6, .02, impulse, moment, null));
        assertFalse(filters.canReactGround(level, floor, 6, .02, impulse, moment, wrong));
        assertTrue(filters.canReactGround(level, floor, 6, .02, impulse, moment, hull));
        assertTrue(forces.isEmpty() && torques.isEmpty());
        assertTrue(filters.reactGround(level, floor, 6, .02, impulse, moment, hull));
        assertFalse(filters.reactGround(level, floor, 6, .02, impulse, moment, hull));
        assertFalse(filters.react(level, floor, 6, .02, impulse, moment, null));
        assertEquals(1, forces.size());
        assertEquals(1, torques.size());
        assertEquals(-4.0 / 8, forces.get(0).y * .02 / 10, 1e-10);
        assertEquals(-8.0 / 50, torques.get(0).z * .02 / 100, 1e-10);
    }
}
