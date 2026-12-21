package dev.voidcraft.adapter.vs;

import dev.voidcraft.adapter.vs.contact.HostLoads;
import dev.voidcraft.adapter.vs.contact.ShipContact;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.world.PhysLevel;

/**
 * Physics thread only, one prepared and authorized two-ship survey. Keep native
 * handling until positive entry clearance and both force queues are known.
 * A refusal after acquisition requires the owner to recover the contact. It
 * cannot enable native collision inside an overlap or discard pending edits.
 */
final class VsPairContact {
    private final VsContactFilters filters;
    private final ShipContact contact;
    private final VsContactFilters.Pair key;
    private final long leftId;
    private long last;
    private boolean held, pending, failed, released;
    private ShipContact.Result result;

    VsPairContact(VsContactFilters filters, ShipContact contact, String dimension,
            long leftId, ShipHandle left, long rightId, ShipHandle right) {
        this.filters = Objects.requireNonNull(filters);
        this.contact = Objects.requireNonNull(contact);
        this.leftId = leftId;
        key = new VsContactFilters.Pair(dimension, leftId, left, rightId, Objects.requireNonNull(right));
    }

    boolean held() { return held; }
    boolean released() { return released; }
    ShipContact.Result result() { return result; }

    boolean arm(VsContactDispatch dispatch, double dt, double horizon, double margin,
            Vector3dc gravity, int budget, ShipContact.Permission permission, Runnable rejected) {
        if (pending || failed || released || !(dt > 0 && dt <= horizon && horizon <= .1)
                || !(margin >= 0 && Double.isFinite(margin)) || !gravity.isFinite() || budget <= 0) return false;
        Objects.requireNonNull(permission);
        Objects.requireNonNull(rejected);
        var acceleration = new Vector3d(gravity);
        pending = dispatch.armPair(key, leftId, (level, step, a, b, loadsA, loadsB) -> {
            try {
                return solve(level, step, a, b, loadsA, loadsB, dt, horizon, margin, acceleration, budget, permission);
            } finally {
                pending = false;
            }
        }, () -> {
            pending = false;
            failed = true;
            rejected.run();
        });
        if (pending) result = null;
        return pending;
    }

    private static ShipContact.Sample sample(PhysShip ship) {
        var t = ship.getTransform();
        return new ShipContact.Sample(t.getPosition(), t.getPositionInModel(), t.getRotation(), ship.getVelocity(),
                ship.getAngularVelocity(), ship.getMass(), ship.getMomentOfInertia());
    }

    private boolean solve(PhysLevel level, long step, PhysShip a, PhysShip b, HostLoads loadsA, HostLoads loadsB,
            double dt, double horizon, double margin, Vector3dc gravity, int budget,
            ShipContact.Permission permission) {
        if (step <= last || held && step != last + 1 || held != filters.owns(key)) return false;
        if (!VsContactFilters.liveBody(a, leftId) || !VsContactFilters.liveBody(b,
                key.firstId() == leftId ? key.secondId() : key.firstId())) return false;
        last = step;
        var left = sample(a);
        var right = sample(b);
        if (!held) {
            double gap = contact.entryGap(left, right, horizon, margin);
            if (!(gap > 0)) return true;
            if (!filters.acquireIsolated(level, key, step, gap)) return false;
            held = true;
        } else {
            double gap = contact.releaseGap(left, right, dt, margin);
            if (gap > 0 && filters.release(level, key, gap, contact.issued() == contact.applied())) {
                held = false;
                released = true;
                contact.seal();
                return true;
            }
        }
        var response = filters.response(key, step, dt, a.getId(), b.getId());
        result = contact.step(step, left, right, ShipContact.Drive.measured(loadsA, gravity),
                ShipContact.Drive.measured(loadsB, gravity), dt, budget, permission, response.bind(level));
        return result != null;
    }
}
