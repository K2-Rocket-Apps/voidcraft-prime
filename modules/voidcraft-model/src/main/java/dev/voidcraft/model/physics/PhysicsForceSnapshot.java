package dev.voidcraft.model.physics;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * What the physics thread observed about one ship on one physics tick, for Issue #11's measurement.
 *
 * <p>This is <b>not</b> a Ship API port payload and does not cross the actuator mailbox. It is the
 * place the inertia tensor, the experimental centre of mass, and the sleep flag land until a
 * gameplay consumer exists. Putting them on {@code MassProperties} now would force every fake,
 * scenario, and persistence test to invent a tensor nobody reads.
 *
 * @param ship the incarnation
 * @param massKg the physics-thread mass
 * @param centreOfMassInModel the game-thread centre of mass the wrench was composed about
 * @param experimentalCentreOfMassInModel {@code PhysShip.centerOfMass}, which is {@code @Experimental}
 * @param bodyOriginInModel the transform's {@code positionInModel}, which is <i>not</i> assumed to
 *     be the centre of mass
 * @param momentOfInertia the physics-thread tensor, in kg·m², on model axes
 * @param sleeping whether Krunch had stopped simulating the body
 * @param physTickDeltaSeconds the {@code PhysTickEvent} delta, which ADR-0005 measured as seconds
 *     despite a milliseconds docstring
 * @param physTickIndex the adapter's own physics-tick counter for this incarnation
 */
public record PhysicsForceSnapshot(
        ShipHandle ship,
        double massKg,
        ModelPoint centreOfMassInModel,
        ModelPoint experimentalCentreOfMassInModel,
        ModelPoint bodyOriginInModel,
        InertiaTensor momentOfInertia,
        boolean sleeping,
        double physTickDeltaSeconds,
        long physTickIndex) {

    public PhysicsForceSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(centreOfMassInModel, "centreOfMassInModel");
        Objects.requireNonNull(experimentalCentreOfMassInModel, "experimentalCentreOfMassInModel");
        Objects.requireNonNull(bodyOriginInModel, "bodyOriginInModel");
        Objects.requireNonNull(momentOfInertia, "momentOfInertia");
        if (!Double.isFinite(massKg) || massKg <= 0.0) {
            throw new IllegalArgumentException("mass must be finite and positive, got " + massKg);
        }
        if (!Double.isFinite(physTickDeltaSeconds)) {
            throw new IllegalArgumentException(
                    "physics tick delta must be finite, got " + physTickDeltaSeconds);
        }
        if (physTickIndex < 0L) {
            throw new IllegalArgumentException(
                    "physics tick index must not be negative, got " + physTickIndex);
        }
    }
}
