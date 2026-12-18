package dev.voidcraft.adapter.vs;

import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.PhysShip;

/**
 * Callback-local state of the remaining hull before this step's cuts.
 * The Classic host can still be integrating material removed in earlier
 * steps. Its force must reproduce the survivor's velocity and spin at
 * the end of this step. Only the survivor impulse enters the work ledger.
 */
record VsSurvivor(double mass, double inertia, Vector3dc origin, Vector3dc previousOffset,
        Quaterniondc endRotation, Vector3dc endSpin) {
    record Response(Vector3d offset, Vector3d force, Vector3d torque) { }

    VsSurvivor snapshot() {
        return new VsSurvivor(mass, inertia, new Vector3d(origin), new Vector3d(previousOffset),
                new org.joml.Quaterniond(endRotation), new Vector3d(endSpin));
    }

    Response map(PhysShip host, Vector3dc impulse, Vector3dc moment, double rate) {
        double nativeMass = host.getMass();
        var tensor = host.getMomentOfInertia();
        double scalar = tensor.m00();
        // This mapping assumes the measured Classic scalar tensor. Refuse
        // anisotropic hosts until the solve uses their rotating tensors.
        if (!(mass > 0 && mass <= nativeMass && Double.isFinite(nativeMass)
                && inertia > 0 && Double.isFinite(inertia) && scalar > 0 && tensor.isFinite()
                && Math.abs(tensor.m11() - scalar) <= scalar * 1e-9
                && Math.abs(tensor.m22() - scalar) <= scalar * 1e-9
                && Math.abs(tensor.m01()) + Math.abs(tensor.m02()) + Math.abs(tensor.m10())
                + Math.abs(tensor.m12()) + Math.abs(tensor.m20()) + Math.abs(tensor.m21()) <= scalar * 1e-9
                && Math.abs(endRotation.lengthSquared() - 1) < 1e-8)) { return null; }
        var transform = host.getTransform();
        var start = transform.getRotation();
        var arm = origin.sub(transform.getPositionInModel(), new Vector3d());
        var offset = arm.rotate(start, new Vector3d());
        var turn = new Vector3d(moment).div(inertia);
        var velocity = new Vector3d(impulse).div(mass).sub(turn.cross(offset, new Vector3d()));
        // Reconcile a jump in model origin separately from rotation of
        // the same lever during the step. A coasting body can need this
        // correction even on a callback with no new contact work.
        var jump = previousOffset.sub(arm, new Vector3d()).rotate(start);
        velocity.add(host.getAngularVelocity().cross(jump, new Vector3d()));
        var sweep = arm.rotate(endRotation).sub(offset);
        velocity.sub(endSpin.cross(sweep, new Vector3d()));
        var force = velocity.mul(rate * nativeMass);
        var torque = turn.mul(rate * scalar);
        return offset.isFinite() && force.isFinite() && torque.isFinite()
                ? new Response(offset, force, torque) : null;
    }
}
