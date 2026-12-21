package dev.voidcraft.adapter.vs;

import dev.voidcraft.adapter.vs.contact.HostLoads;
import dev.voidcraft.adapter.vs.contact.ShipContact;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
    private boolean held, failed, released;
    private final CountDownLatch retired = new CountDownLatch(1);
    private VsContactDispatch pending;
    private volatile boolean stopping;
    private ShipContact.Result result;

    VsPairContact(VsContactFilters filters, ShipContact contact, String dimension,
            long leftId, ShipHandle left, long rightId, ShipHandle right) {
        this.filters = Objects.requireNonNull(filters);
        this.contact = Objects.requireNonNull(contact);
        this.leftId = leftId;
        key = new VsContactFilters.Pair(dimension, leftId, left, rightId, Objects.requireNonNull(right));
    }

    boolean stopping() { return stopping; }
    boolean held() { return held; }
    boolean released() { return released; }
    ShipContact.Result result() { return result; }

    boolean arm(VsContactDispatch dispatch, double dt, double horizon, double margin,
            Vector3dc gravity, int budget, ShipContact.Permission permission, Runnable rejected) {
        // Only the physics thread writes pending. Expire the old queue even
        // when the server has requested retirement. A missing local interval
        // must reject once and detach both slots before any new submission.
        if (pending != null) pending.expire();
        if (failed || released || !(dt > 0 && dt <= horizon && horizon <= .1)
                || !(margin >= 0 && Double.isFinite(margin)) || !gravity.isFinite() || budget <= 0) return false;
        Objects.requireNonNull(permission);
        Objects.requireNonNull(rejected);
        var acceleration = new Vector3d(gravity);
        synchronized (retired) {
            if (stopping || pending != null) return false;
            pending = Objects.requireNonNull(dispatch);
        }
        boolean armed = false;
        try {
            armed = dispatch.armPair(key, leftId, (level, step, a, b, loadsA, loadsB) ->
                    solve(level, step, a, b, loadsA, loadsB, dt, horizon, margin, acceleration, budget, permission),
                    () -> {
                        failed = true;
                        try {
                            rejected.run();
                        } finally {
                            finish();
                        }
                    }, this::finish);
            if (armed) result = null;
            return armed;
        } finally {
            if (!armed) finish();
        }
    }

    private void finish() {
        synchronized (retired) {
            pending = null;
            if (stopping) closeProducer();
        }
    }

    private void closeProducer() {
        if (contact.retire(0)) retired.countDown();
    }

    // Server shutdown only. An armed window may not have reached step()
    // yet. Keep it alive through the final reaction and witness publication.
    // A timeout leaves ownership with this pair, never with native physics.
    boolean retire(long waitNanos) {
        if (waitNanos < 0) throw new IllegalArgumentException("negative wait");
        synchronized (retired) {
            stopping = true;
            if (pending == null) closeProducer();
        }
        try {
            return retired.await(waitNanos, TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    static ShipContact.Sample sample(PhysShip ship) {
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
