package dev.voidcraft.model.ship;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * A ship's mass and where it acts.
 *
 * <p>The centre of mass is reported in model space because that is the space it is stable in: it
 * names a place on the ship, and it moves when the ship is damaged or repaired rather than when the
 * ship turns. Torque arms are taken against this point, not against the rigid body origin — see
 * {@link dev.voidcraft.model.space.BodyOffset} for why those are not the same thing.
 *
 * <p><b>The inertia tensor is deliberately absent.</b> It lives on
 * {@link dev.voidcraft.model.physics.PhysicsForceSnapshot} until a gameplay consumer exists —
 * putting it here would force every fake, scenario, and persistence test to invent a tensor nobody
 * reads. Issue #11 recorded the live tensor on that snapshot; ADR-0011 is the record of the
 * measurement. Until a control-allocation issue consumes it, no Ship API caller may treat the
 * snapshot tensor as an input. Which point the tensor is taken about remains unconsumed.
 *
 * @param massKg the ship's total mass in kilograms; positive and finite
 * @param centreOfMassInModel where that mass acts, in the ship's own space
 */
public record MassProperties(double massKg, ModelPoint centreOfMassInModel) {

    public MassProperties {
        Objects.requireNonNull(centreOfMassInModel, "centreOfMassInModel");
        if (!Double.isFinite(massKg) || massKg <= 0.0) {
            throw new IllegalArgumentException("ship mass must be finite and positive, got " + massKg);
        }
    }
}
