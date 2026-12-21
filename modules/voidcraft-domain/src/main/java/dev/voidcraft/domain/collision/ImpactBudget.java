package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldVector;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deformation ceiling for one witnessed response. The book retains the ideal admission for audit.
 * Work is evaluated in the pair's centre-of-mass frame, or the stationary terrain frame. The
 * tracker's reaction already excludes the known external linear impulse. Use its actual response
 * interval (which can start one step after the sweep), never a later game tick or a damaged mass.
 */
record ImpactBudget(double before, double after, double external, long loss, long slide, long normal) {
    static ImpactBudget measure(ContactEpisodeBook.Diagnostic evidence) {
        return measure(evidence.witness(), evidence.trace().orElseThrow().ledger().authorizedJoules().value(),
                evidence.limit());
    }

    record Limit(int pairs, long perPair) {
        static final Limit SINGLE = new Limit(1, Long.MAX_VALUE);
    }

    /** A shared reaction belongs to a connected set of contacts. Sum signed work on unique bodies
     * before clamping, so a neighbour gaining kinetic energy cancels the donor's loss.
     */
    static Limit shared(List<CollisionWitness> witnesses, int pairs) {
        if (pairs <= 1) { return Limit.SINGLE; }
        Map<ShipKey, CollisionWitness.Body> bodies = new LinkedHashMap<>();
        for (var witness : witnesses) {
            if (!add(bodies, witness.bodyA())
                    || witness.bodyB() instanceof CollisionWitness.Body other && !add(bodies, other)) {
                return new Limit(pairs, 0);
            }
        }
        double drop = 0;
        for (var body : bodies.values()) {
            var mean = velocity(body, false).plus(velocity(body, true)).scaled(0.5);
            drop += spin(body, false) - spin(body, true)
                    - body.derivedImpulse().orElse(WorldVector.ZERO).dot(mean);
        }
        return new Limit(pairs, Double.isFinite(drop) ? Math.max(0, (long) drop) / pairs : 0);
    }

    private static boolean add(Map<ShipKey, CollisionWitness.Body> bodies, CollisionWitness.Body body) {
        if (changed(body)) { return false; }
        var key = body.beforeResponse().kinematics().ship().ship();
        var old = bodies.putIfAbsent(key, body);
        return old == null || old.beforeResponse().equals(body.beforeResponse()) && old.after().equals(body.after())
                && old.derivedImpulse().equals(body.derivedImpulse());
    }

    static ImpactBudget measure(CollisionWitness witness, long ideal, Limit limit) {
        var a = witness.bodyA();
        var b = witness.bodyB() instanceof CollisionWitness.Body body ? body : null;
        double invA = inverse(a);
        double invB = inverse(b);
        if (!(invA + invB > 0) || changed(a) || changed(b)) {
            return new ImpactBudget(0, 0, 0, 0, 0, 0);
        }
        double mass = 1 / (invA + invB);
        WorldVector pre = velocity(a, false).minus(velocity(b, false));
        WorldVector post = velocity(a, true).minus(velocity(b, true));
        WorldVector reaction = a.derivedImpulse().orElse(WorldVector.ZERO).scaled(invA);
        if (b != null) {
            reaction = reaction.minus(b.derivedImpulse().orElse(WorldVector.ZERO).scaled(invB));
        }
        double before = mass * pre.dot(pre) / 2 + spin(a, false) + spin(b, false);
        double after = mass * post.dot(post) / 2 + spin(a, true) + spin(b, true);
        double external = mass * post.minus(pre).minus(reaction).dot(pre.plus(post)) / 2;
        double drop = before + external - after;
        long loss = Double.isFinite(drop) ? Math.max(0, (long) drop) : 0;
        long usable = Math.min(limit.perPair(), loss / limit.pairs());
        long friction = SlideMeasure.of(witness).work(SlideMeasure.NOMINAL_FRICTION);
        long slide = Math.min(usable, friction / limit.pairs());
        // D-08: use a quarter-block settling drop at standard gravity as the unassisted
        // touchdown threshold. Beyond yield the measured loss already excludes elastic rebound.
        double speed = witness.closingSpeed();
        long normal = speed * speed <= 2 * 9.80665 * 0.25 ? 0 : Math.min(ideal, usable - slide);
        return new ImpactBudget(before, after, external, loss, slide, normal);
    }

    /** Never borrow from a later pulse, slide credit, cap release or work already committed. */
    long principal(EpisodeRecord episode) {
        var ledger = episode.ledger();
        if (ledger.released(WorkLedger.ReleaseReason.BACKPRESSURE) > 0) { return 0; }
        return Math.min(normal, episode.entries().stream().filter(e -> e.type() == EpisodeRecord.EntryType.IMPACT)
                .findFirst().map(e -> e.joules() - e.capped()).orElse(0L));
    }

    long remaining(EpisodeRecord episode) {
        return remaining(episode, principal(episode));
    }

    static long remaining(EpisodeRecord episode, long normal) {
        long first = episode.entries().stream().filter(e -> e.type() == EpisodeRecord.EntryType.IMPACT)
                .findFirst().map(e -> e.joules() - e.capped()).orElse(0L);
        var ledger = episode.ledger();
        long spent = ledger.consumed() + ledger.released(WorkLedger.ReleaseReason.REFUSED);
        return Math.min(ledger.pending(), Math.max(0, Math.min(normal, first) - spent));
    }

    static long slideAdmitted(EpisodeRecord episode) {
        long total = 0;
        for (EpisodeRecord.Entry entry : episode.entries()) {
            if (entry.type() == EpisodeRecord.EntryType.SLIDE) {
                total = Math.addExact(total, Math.max(0, entry.joules() - entry.capped()));
            }
        }
        return total;
    }

    private static boolean changed(CollisionWitness.Body body) {
        if (body == null || body.derivedImpulse().isEmpty()) { return false; }
        var a = body.beforeResponse().kinematics();
        var b = body.after().kinematics();
        return !a.mass().equals(b.mass()) || !a.momentOfInertia().equals(b.momentOfInertia());
    }

    private static double inverse(CollisionWitness.Body body) {
        return body == null || body.derivedImpulse().isEmpty() ? 0
                : 1 / body.beforeResponse().kinematics().mass().massKg();
    }

    private static WorldVector velocity(CollisionWitness.Body body, boolean after) {
        if (inverse(body) == 0) { return WorldVector.ZERO; }
        return (after ? body.after() : body.beforeResponse()).kinematics().linearVelocityMetresPerSecond();
    }

    private static double spin(CollisionWitness.Body body, boolean after) {
        if (inverse(body) == 0) { return 0; }
        var sample = (after ? body.after() : body.beforeResponse()).kinematics();
        var omega = sample.frame().toModel(sample.angularVelocityRadiansPerSecond());
        return omega.dot(sample.momentOfInertia().times(omega)) / 2;
    }
}
