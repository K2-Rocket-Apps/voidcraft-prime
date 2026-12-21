package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.Manifold.Body;

import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Instantaneous change of velocity expressed about the host's old centre.
 * The physical impulses remain those on the two surviving hulls. The host
 * equivalent replaces a contact impulse, never adds a second one. This
 * isolated calculation does not integrate the two centres across a step.
 */
record HostResponse(Vector3d impulse, Vector3d torque) {
    // Native and solver mass edits both retain centre velocity and spin.
    // Re-express the *old* relative offset at the new orientation. Only
    // subtract the jump in model origins. A rotation with no change of
    // origin has already been handled by atEnd.
    static Vector3d rebase(Vector3dc before, Vector3dc now, Quaterniondc rotation, Vector3dc spin) {
        var displacement = before.sub(now, new Vector3d()).rotate(rotation);
        var adjustment = spin.cross(displacement, new Vector3d());
        if (!adjustment.isFinite()) throw new IllegalArgumentException("invalid change of centre");
        return adjustment;
    }

    static HostResponse equivalent(Body host, Body survivor, Quaterniondc orientation, Vector3dc impulse, Vector3dc torque) {
        if (!(survivor.mass > 0 && survivor.mass <= host.mass && Double.isFinite(host.mass))
                || !impulse.isFinite() || !torque.isFinite())
            throw new IllegalArgumentException("invalid contact or hull masses");
        var turn = survivor.inverse.transform(torque, new Vector3d());
        // dv(old centre) = dv(new centre) + dw x (old centre - new centre).
        var offset = host.origin.sub(survivor.origin, new Vector3d()).rotate(orientation);
        var velocity = turn.cross(offset, new Vector3d()).fma(1 / survivor.mass, impulse);
        var sent = velocity.mul(host.mass);
        var moment = host.I.transform(turn, new Vector3d());
        if (!sent.isFinite() || !moment.isFinite())
            throw new IllegalArgumentException("invalid inertia or centre");
        return new HostResponse(sent, moment);
    }

    // Transfer the same final velocity as the two origins rotate apart.
    // Keep this separate from instantaneous response. A constant force
    // through host substeps cannot in general also match the final pose.
    HostResponse atEnd(Body host, Body survivor, Quaterniondc initial) {
        return atEnd(host, survivor, initial, survivor.spin);
    }

    HostResponse atEnd(Body host, Body survivor, Quaterniondc initial, Vector3dc terminal) {
        var offset = survivor.origin.sub(host.origin, new Vector3d());
        var change = offset.rotate(survivor.q, new Vector3d()).sub(offset.rotate(initial));
        var corrected = new Vector3d(impulse).fma(-host.mass, terminal.cross(change, new Vector3d()));
        if (!corrected.isFinite()) throw new IllegalArgumentException("invalid final spin");
        return new HostResponse(corrected, torque);
    }
}
