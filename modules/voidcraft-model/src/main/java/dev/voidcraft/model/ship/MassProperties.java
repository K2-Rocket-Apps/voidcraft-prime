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
 * <p><b>The inertia tensor is deliberately absent here.</b> Issue #12 consumed it — ADR-0011 left
 * both the consumer and the reference point to that issue — and it landed on
 * {@link ShipKinematics#momentOfInertia()} rather than on this record, because this record also
 * names ships in persistence and fixture paths that have no physics view, and a tensor invented
 * for those would be exactly the placeholder ADR-0011 refused to create. The physics view is the
 * one place every value is observed rather than authored. See ADR-0014.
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
