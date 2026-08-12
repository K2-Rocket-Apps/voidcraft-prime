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
 * <p><b>The inertia tensor is deliberately absent.</b> ADR-0001 records that the getter is stable,
 * but nothing has ever measured which point or which axes Valkyrien Skies reports it about, and a
 * wrong convention there is wrong angular control rather than a visible error. Issue #11 owns force
 * and inertia semantics and is where the tensor lands, with the measurement that fixes its
 * convention. Until then no consumer can quietly depend on a guess.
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
