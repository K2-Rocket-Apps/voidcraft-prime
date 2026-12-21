package dev.voidcraft.adapter.vs;

import dev.voidcraft.adapter.vs.contact.ShipContact;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.world.PhysLevel;

/** One authorized survey. Only the physics callback may schedule it or inspect its active filter. */
final class VsPairDriver {
    private final VsContactFilters.Pair key;
    private final VsPairContact pair;
    private final ShipContact contact;
    private final long leftId, rightId;
    private final Vector3d gravity;
    private final int budget;
    private final double accelerationBound;
    private final ShipContact.Permission permission;
    // Physics thread. The owner reserves a nonblocking sink for this survey
    // before acquisition. Never dispatch a proposed or half-drained frame.
    private final Consumer<ShipContact.Geometry> geometry;
    private final Runnable released, rejected;
    private final Map<Long, ShipHandle> bindings;
    private VsContactDispatch pending;

    // Physics thread only. Changes arrive after both host callbacks have accepted the reaction.
    // Keep the losses through seat changes and the entire edit backlog, including after a fault.
    private final Set<BlockCell> leftLosses = new HashSet<>();
    private final Set<BlockCell> rightLosses = new HashSet<>();
    private boolean failed;

    VsPairDriver(VsContactFilters filters, VsContactFilters.Pair key, long leftId, ShipContact contact,
            Vector3dc gravity, double accelerationBound, int budget, ShipContact.Permission permission,
            Consumer<ShipContact.Geometry> geometry, Runnable released, Runnable rejected) {
        if (key.second() == null || leftId != key.firstId() && leftId != key.secondId()
                || !Double.isFinite(accelerationBound) || accelerationBound < 0
                || !gravity.isFinite() || budget <= 0) throw new IllegalArgumentException("invalid survey");
        this.key = key;
        this.leftId = leftId;
        rightId = leftId == key.firstId() ? key.secondId() : key.firstId();
        this.contact = Objects.requireNonNull(contact);
        this.gravity = new Vector3d(gravity);
        this.budget = budget;
        this.accelerationBound = accelerationBound;
        this.permission = Objects.requireNonNull(permission);
        this.geometry = Objects.requireNonNull(geometry);
        this.released = Objects.requireNonNull(released);
        this.rejected = Objects.requireNonNull(rejected);
        bindings = Map.of(key.firstId(), key.first(), key.secondId(), key.second());
        pair = new VsPairContact(filters, contact, key.dimension(), leftId, bindings.get(leftId),
                rightId, bindings.get(rightId));
    }

    boolean failed(long id, ShipHandle ship, BlockCell cell) {
        return ship.equals(bindings.get(id)) && (id == leftId ? leftLosses : rightLosses).contains(cell);
    }

    private void remember(ShipContact.Geometry frame) {
        for (var change : frame.changes()) {
            if (change.remaining() != 0) continue;
            var at = change.cell();
            (at.side() == 0 ? leftLosses : rightLosses).add(new BlockCell(at.x(), at.y(), at.z()));
        }
    }

    boolean in(String dimension) {
        return key.dimension().equals(dimension);
    }

    boolean released() {
        return pair.released();
    }

    boolean matches(ShipHandle a, ShipHandle b) {
        return key.first().equals(a) && key.second().equals(b) || key.first().equals(b) && key.second().equals(a);
    }

    void expire() {
        if (pending != null) pending.expire();
    }

    // A removed witness dimension stops advancing its local clock. Cancel
    // explicitly in that case, including when retirement is already waiting.
    void missingStep() {
        if (pending != null) pending.close();
        if (pair.held() && !pair.stopping()) reject();
    }

    private void reject() {
        pending = null;
        if (!failed) {
            failed = true;
            rejected.run();
        }
    }

    private boolean skipped() {
        if (pair.held() && !pair.stopping()) reject();
        return false;
    }

    // A true return transfers publication to the drain. Before acquisition a native
    // load on this pair takes precedence. Other loads enter the measured host queues.
    boolean schedule(PhysLevel level, DimensionKey dimension, Map<DimensionKey, Long> clocks, long step,
            double dt, LongFunction<ShipHandle> live, boolean nativeLoad, Runnable publish, Runnable refuse) {
        expire();
        if (failed || pair.stopping() || pair.released() || pending != null) return false;
        if (nativeLoad || !(dt > 0 && dt <= .1) || !key.dimension().equals(level.getDimension())
                || !bindings.get(leftId).equals(live.apply(leftId))
                || !bindings.get(rightId).equals(live.apply(rightId))) return skipped();
        double horizon = Math.min(3 * dt, .1);
        double margin = .5 * accelerationBound * horizon * horizon;
        if (!pair.held()) {
            var a = level.getShipById(leftId);
            var b = level.getShipById(rightId);
            if (!VsContactFilters.liveBody(a, leftId) || !VsContactFilters.liveBody(b, rightId)
                    || !contact.mayMeet(VsPairContact.sample(a), VsPairContact.sample(b), horizon, margin)) {
                return false;
            }
        }
        var dispatch = VsContactDispatch.at(level, dimension, clocks, step, bindings, live);
        dispatch.afterReaction(() -> {
            pending = null;
            var result = pair.result();
            if (result != null) {
                remember(result.geometry());
                geometry.accept(result.geometry());
            }
            if (pair.released()) released.run();
            publish.run();
        });
        if (!pair.arm(dispatch, dt, horizon, margin, gravity, budget, permission, () -> {
            try {
                refuse.run();
            } finally {
                reject();
            }
        })) {
            dispatch.close();
            return skipped();
        }
        pending = dispatch;
        return true;
    }

    boolean retire(long waitNanos) {
        return pair.retire(waitNanos);
    }
}
