package dev.voidcraft.adapter.vs;

import dev.voidcraft.adapter.vs.contact.ShipContact;
import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.domain.collision.CollisionStepRing.Ownership;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Objects;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.world.PhysLevel;

/**
 * ADR-0182. One physics-thread owner per simulation. Track only filters confirmed
 * by the engine, never requests or predicted collisions. The caller supplies
 * current bindings and is responsible for the coverage, defense and journal
 * checks before acquisition, and native shape and mass checks before release.
 * No engine object survives a callback.
 */
final class VsContactFilters {
    /** A null second handle denotes the dimension's ground body, never a missing ship. */
    record Pair(String dimension, long firstId, ShipHandle first, long secondId, ShipHandle second) {
        Pair {
            Objects.requireNonNull(dimension);
            Objects.requireNonNull(first);
            if (firstId == secondId || second != null && first.ship().equals(second.ship())) {
                throw new IllegalArgumentException("self contact");
            }
            if (second != null && firstId > secondId) {
                long id = firstId;
                firstId = secondId;
                secondId = id;
                ShipHandle handle = first;
                first = second;
                second = handle;
            }
        }

        private Filter key() {
            return new Filter(dimension, Math.min(firstId, secondId), Math.max(firstId, secondId));
        }
    }

    // ContactSolver follows survey order. VS ownership follows engine ID
    // order. Bind both identities before the trial, never infer a second
    // endpoint from a single match or reorder the live solver vectors.
    Response response(Pair pair, long step, double dt, long leftId, long rightId) {
        return new Response(pair, step, dt, leftId, rightId);
    }

    final class Response {
        private final Pair pair;
        private final long step;
        private final double dt;
        private final boolean forward;
        private final boolean valid;
        private boolean ready, consumed;
        private Vector3d impulse, firstMoment, secondMoment, relative;
        private VsSurvivor first, second;

        private Response(Pair pair, long step, double dt, long leftId, long rightId) {
            this.pair = pair;
            this.step = step;
            this.dt = dt;
            forward = leftId == pair.firstId() && rightId == pair.secondId();
            valid = pair.second() != null && (forward
                    || leftId == pair.secondId() && rightId == pair.firstId());
        }

        private Vector3d oriented(Vector3dc v) {
            return new Vector3d(v).mul(forward ? 1 : -1);
        }

        // Each review supersedes the entire previous trial, even on refusal.
        // The level stays on the physics callback. Never retain it in a
        // persistent contact, receipt, or deferred server edit.
        ShipContact.Reaction bind(PhysLevel level) {
            return new ShipContact.Reaction() {
                private VsSurvivor hull(ShipContact.Survivor state) {
                    return new VsSurvivor(state.mass(), state.inertia(), state.origin(),
                            state.previousArm(), state.rotation(), state.spin());
                }

                @Override
                public boolean review(ShipContact.Proposal proposal) {
                    return Response.this.review(level, proposal.impulse(), proposal.leftMoment(),
                            proposal.rightMoment(), proposal.relative(), hull(proposal.left()), hull(proposal.right()));
                }

                @Override
                public boolean submit() {
                    return Response.this.submit(level);
                }
            };
        }

        boolean review(PhysLevel level, Vector3dc j, Vector3dc leftMoment, Vector3dc rightMoment,
                Vector3dc drift, VsSurvivor left, VsSurvivor right) {
            ready = false;
            if (!valid || consumed || left == null || right == null || j == null
                    || leftMoment == null || rightMoment == null || drift == null) { return false; }
            impulse = oriented(j);
            firstMoment = oriented(forward ? leftMoment : rightMoment);
            secondMoment = oriented(forward ? rightMoment : leftMoment);
            relative = oriented(drift);
            first = (forward ? left : right).snapshot();
            second = (forward ? right : left).snapshot();
            ready = canReactSurvivors(level, pair, step, dt, impulse,
                    firstMoment, secondMoment, relative, first, second);
            return ready;
        }

        boolean submit(PhysLevel level) {
            if (!ready || consumed) { return false; }
            consumed = true;
            return reactSurvivors(level, pair, step, dt, impulse,
                    firstMoment, secondMoment, relative, first, second);
        }
    }

    private record Filter(String dimension, long low, long high) { }

    private final Map<Filter, Pair> active = new HashMap<>();

    boolean empty() {
        return active.isEmpty();
    }

    /**
     * Snapshot after all filter transitions for this interval and before ordinary resistance.
     * Missing or rebound IDs invalidate the sample. Publishing an unowned interval in that case
     * could charge a native collision for a force that came from the contact solver.
     */
    Optional<Map<ShipHandle, Ownership>> claims(String dimension, Map<Long, ShipHandle> live) {
        if (live.size() > CollisionStepRing.MAX_BODIES) { return Optional.empty(); }
        var identities = new HashSet<ShipKey>();
        for (var ship : live.values()) {
            if (ship == null || !identities.add(ship.ship())) { return Optional.empty(); }
        }
        var terrain = new HashSet<ShipHandle>();
        var peers = new HashMap<ShipHandle, Set<ShipHandle>>();
        for (Pair pair : active.values()) {
            if (!dimension.equals(pair.dimension())) { continue; }
            if (!pair.first().equals(live.get(pair.firstId()))) { return Optional.empty(); }
            if (pair.second() == null) {
                if (live.containsKey(pair.secondId())) { return Optional.empty(); }
                terrain.add(pair.first());
            } else {
                if (!pair.second().equals(live.get(pair.secondId()))) { return Optional.empty(); }
                peers.computeIfAbsent(pair.first(), ignored -> new HashSet<>()).add(pair.second());
                peers.computeIfAbsent(pair.second(), ignored -> new HashSet<>()).add(pair.first());
            }
        }
        var result = new HashMap<ShipHandle, Ownership>();
        for (var handle : terrain) {
            result.put(handle, new Ownership(true, peers.getOrDefault(handle, Set.of())));
        }
        peers.forEach((handle, others) -> {
            if (!terrain.contains(handle)) { result.put(handle, new Ownership(false, others)); }
        });
        return Optional.of(Map.copyOf(result));
    }

    boolean owns(Pair current) {
        return current.equals(active.get(current.key()));
    }

    // A single pair key does not detect an engine ID rebound on a
    // different pair. Check the dimension before calling the engine.
    // Rebuild only on acquisition, so rejected disables and failed
    // releases cannot leave a second, divergent ownership table.
    private static final class Bindings {
        private final Map<Long, ShipHandle> bodies = new HashMap<>();
        private final Map<ShipKey, Long> ids = new HashMap<>();
        private Long ground;

        boolean add(Pair pair) {
            return bind(pair.firstId(), pair.first()) && bind(pair.secondId(), pair.second());
        }

        private boolean bind(long id, ShipHandle ship) {
            if (ship == null) {
                if (bodies.containsKey(id) || ground != null && ground != id) { return false; }
                ground = id;
                return true;
            }
            if (ground != null && ground == id) { return false; }
            ShipHandle previous = bodies.putIfAbsent(id, ship);
            if (previous != null) { return previous.equals(ship); }
            return bodies.size() <= CollisionStepRing.MAX_BODIES && ids.putIfAbsent(ship.ship(), id) == null;
        }
    }

    private boolean compatible(Pair current) {
        var bindings = new Bindings();
        for (Pair pair : active.values()) {
            if (pair.dimension().equals(current.dimension()) && !bindings.add(pair)) { return false; }
        }
        return bindings.add(current);
    }

    // An isolated solver cannot deliver two independent reactions to the
    // same moving body. Leave the second contact native at admission, before
    // disabling a pair that deliver() would necessarily reject.
    boolean acquireIsolated(PhysLevel level, Pair current, long step, double gap) {
        if (!current.dimension().equals(level.getDimension()) || !isolated(current)
                || !available(current, step) || !liveBody(level.getShipById(current.firstId()), current.firstId())
                || current.second() != null && !liveBody(level.getShipById(current.secondId()), current.secondId())) {
            return false;
        }
        return acquire(level, current, gap);
    }

    private boolean available(Pair pair, long step) {
        var last = reactions.get(pair.dimension());
        return step > 0 && (last == null || step > last.step || step == last.step
                && !last.bodies.contains(pair.firstId())
                && (pair.second() == null || !last.bodies.contains(pair.secondId())));
    }

    boolean acquire(PhysLevel level, Pair current, double gap) {
        if (!current.dimension().equals(level.getDimension()) || !Double.isFinite(gap) || gap <= 0) {
            return false;
        }
        Filter key = current.key();
        if (active.containsKey(key) || !compatible(current)
                || !level.disableCollisionBetween(current.firstId(), current.secondId())) {
            return false;
        }
        active.put(key, current);
        return true;
    }

    // Dimension callbacks run before queue drains. Their drain order need not
    // match the global firing order. Retain one step per dimension across
    // release and immediate reacquisition, even with a new partner.
    private static final class Reactions {
        long step;
        final Set<Long> bodies = new HashSet<>();
    }
    private final Map<String, Reactions> reactions = new HashMap<>();

    /**
     * Deliver a balanced, already authorized isolated solve at the caller's current callback.
     * The impulse points from the canonical first body to the second. The two moments
     * use that same sign convention and their respective world mass centres.
     * A terrain solve accounts for ground and ejecta separately and passes no second moment.
     */
    boolean react(PhysLevel level, Pair pair, long step, double dt, Vector3dc impulse,
            Vector3dc firstMoment, Vector3dc secondMoment) {
        return react(level, pair, step, dt, impulse, firstMoment, secondMoment, null);
    }

    /**
     * Pass the free relative velocity (second minus first) after forecasting
     * propulsion when it differs from the velocity at callback entry.
     */
    boolean react(PhysLevel level, Pair pair, long step, double dt, Vector3dc impulse,
            Vector3dc firstMoment, Vector3dc secondMoment, Vector3dc drivenRelativeVelocity) {
        return deliver(level, pair, step, dt, impulse, firstMoment, secondMoment,
                drivenRelativeVelocity, null, null, true);
    }

    // Trial checks have no delivery side effects. Revalidate at submission,
    // as either body or its ownership may have changed in the meantime.
    boolean canReactSurvivors(PhysLevel level, Pair pair, long step, double dt, Vector3dc impulse,
            Vector3dc firstMoment, Vector3dc secondMoment, Vector3dc velocity, VsSurvivor a, VsSurvivor b) {
        return a != null && b != null && velocity != null && pair.second() != null
                && deliver(level, pair, step, dt, impulse, firstMoment, secondMoment, velocity, a, b, false);
    }

    boolean reactSurvivors(PhysLevel level, Pair pair, long step, double dt, Vector3dc impulse,
            Vector3dc firstMoment, Vector3dc secondMoment, Vector3dc velocity, VsSurvivor a, VsSurvivor b) {
        return a != null && b != null && velocity != null && pair.second() != null
                && deliver(level, pair, step, dt, impulse, firstMoment, secondMoment, velocity, a, b, true);
    }

    // Impulse and moment use the same sign as react(). The separately
    // balanced terrain and ejecta ledger has no dynamic second VS body.
    boolean canReactGround(PhysLevel level, Pair pair, long step, double dt, Vector3dc impulse,
            Vector3dc moment, VsSurvivor hull) {
        return hull != null && pair.second() == null
                && deliver(level, pair, step, dt, impulse, moment, null, null, hull, null, false);
    }

    boolean reactGround(PhysLevel level, Pair pair, long step, double dt, Vector3dc impulse,
            Vector3dc moment, VsSurvivor hull) {
        return hull != null && pair.second() == null
                && deliver(level, pair, step, dt, impulse, moment, null, null, hull, null, true);
    }

    private boolean deliver(PhysLevel level, Pair pair, long step, double dt, Vector3dc impulse,
            Vector3dc firstMoment, Vector3dc secondMoment, Vector3dc drivenRelativeVelocity,
            VsSurvivor a, VsSurvivor b, boolean submit) {
        boolean terrain = pair.second() == null;
        if (!owns(pair) || !pair.dimension().equals(level.getDimension()) || !available(pair, step)
                || !(dt > 0 && dt <= .1) || impulse == null || firstMoment == null
                || terrain != (secondMoment == null) || !isolated(pair)) {
            return false;
        }
        PhysShip first = level.getShipById(pair.firstId());
        PhysShip second = terrain ? null : level.getShipById(pair.secondId());
        if (!liveBody(first, pair.firstId()) || !terrain && !liveBody(second, pair.secondId())) { return false; }
        var force = new Vector3d(impulse).div(dt);
        var torque = new Vector3d(firstMoment).div(-dt);
        var other = terrain ? null : new Vector3d(secondMoment).div(dt);
        if (!force.isFinite() || !torque.isFinite() || !terrain && !other.isFinite()) { return false; }
        var centre = first.getTransform().getPosition();
        var target = terrain ? null : second.getTransform().getPosition();
        if (!centre.isFinite() || !terrain && !target.isFinite()) { return false; }
        var reaction = new Vector3d(force).negate();
        VsSurvivor.Response left = null;
        if (a != null) {
            left = a.map(first, new Vector3d(impulse).negate(), new Vector3d(firstMoment).negate(), 1 / dt);
            if (left == null) { return false; }
            reaction = left.force();
            torque = left.torque();
        }
        if (!terrain) {
            var arm = new Vector3d(target).sub(centre);
            if (left != null) {
                var right = b.map(second, impulse, secondMoment, 1 / dt);
                if (right == null) { return false; }
                arm.add(right.offset()).sub(left.offset());
                force = right.force();
                other = right.torque();
            }
            // Sum angular impulses about the first centre. Checking both endpoints
            // before submission also prevents paying half of a disappearing pair.
            // Twenty semi-implicit substeps integrate 21/40 of the change in
            // velocity into position. Expanding pEnd x momentumEnd leaves
            // the complementary 19/40 of the free drift in the impulse arm.
            var relative = drivenRelativeVelocity == null
                    ? new Vector3d(second.getVelocity()).sub(first.getVelocity()) : drivenRelativeVelocity;
            var residual = arm.fma(19.0 / 40 * dt, relative)
                    .cross(impulse).add(secondMoment).sub(firstMoment);
            if (!(residual.length() < .01)) { return false; }
        }
        if (!submit) { return true; }
        var last = reactions.computeIfAbsent(pair.dimension(), ignored -> new Reactions());
        if (step > last.step) {
            last.bodies.clear();
            last.step = step;
        }
        last.bodies.add(pair.firstId());
        if (!terrain) { last.bodies.add(pair.secondId()); }
        first.applyWorldForce(reaction, centre);
        first.applyWorldTorque(torque);
        if (!terrain) {
            second.applyWorldForce(force, target);
            second.applyWorldTorque(other);
        }
        return true;
    }

    private static boolean liveBody(PhysShip body, long id) {
        if (body == null || body.getId() != id || body.isStatic()) return false;
        // The survey and lever arms assume one metre per model unit (ADR-0006).
        // Recheck before sending either reaction as well as before acquisition.
        var transform = body.getTransform();
        if (transform == null) return false;
        var scale = transform.getScaling();
        return scale != null && scale.x() == 1 && scale.y() == 1 && scale.z() == 1;
    }

    // A body with multiple owned contacts needs a joint solve. Other ships
    // hitting the same immovable terrain do not share its kinetic energy.
    private boolean isolated(Pair current) {
        for (Pair other : active.values()) {
            if (!current.dimension().equals(other.dimension()) || current.equals(other)) { continue; }
            if (current.first().equals(other.first()) || current.first().equals(other.second())
                    || current.second() != null && (current.second().equals(other.first())
                    || current.second().equals(other.second()))) { return false; }
        }
        return true;
    }

    boolean release(PhysLevel level, Pair current, double clearance, boolean settled) {
        if (!settled || !Double.isFinite(clearance) || clearance <= 0
                || !current.dimension().equals(level.getDimension()) || !owns(current)
                || !level.enableCollisionBetween(current.firstId(), current.secondId())) {
            return false;
        }
        active.remove(current.key());
        return true;
    }
}
