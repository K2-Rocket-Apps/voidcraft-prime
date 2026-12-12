package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.ContactAuthorization;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Authorized soft contact (Issue #664, B6): the one place that says whether a contact that is about to open an
 * episode is an authorized soft contact, a recovery situation, or a real impact.
 *
 * <p>Server systems write to it through explicit grants: the ship lifecycle (a ship created this boot), A2's tracker
 * (a teleport, a dimension change, a step that began in overlap, a new body incarnation), scenario and spawn pads,
 * drydock clamps, hangar bays and tractor DOCK. Nothing a client or a player's command sends reaches it. The contact
 * episode book consults it once, when an episode opens, and stores the decision on the episode.
 *
 * <p>The rules (the issue's section 3.2):
 * <ul>
 *   <li>a grant only ever removes impact work, only for its ship and its scope (any body, the world, or one named
 *       ship), only until it ends, and only while the closing speed at first contact is at or under its tolerance;
 *       a 60 m/s "docking" is a ram;</li>
 *   <li>{@code RECOVERY} and {@code SUPPORTED} grants end by observed state: once the ship has been seen with no
 *       contact for {@link #SETTLE_STEPS} consecutive physics steps after {@link #MIN_RECOVERY_STEPS}, or at the
 *       latest at their timer; {@code CONTROLLED} grants are refreshed or revoked by their producer;</li>
 *   <li>everything unrecognized is an impact, classified by A2.</li>
 * </ul>
 *
 * <p>Bounded: at most {@link #MAX_GRANTS_PER_SHIP} grants per ship and {@link #MAX_SHIPS} ships; lookups touch only
 * the two participants' lists. Expiry is lazy, on lookup and on the bounded settle pass over ships holding a
 * {@code RECOVERY} grant. Nothing here is persisted: a decision lives on the episode it classified.
 */
public final class ContactAuthorizations {

    /** The most grants one ship holds; a new grant past it replaces the one that ends soonest. */
    public static final int MAX_GRANTS_PER_SHIP = 8;
    /** The most ships holding grants; past it the grant is refused (and the contact stays an impact). */
    public static final int MAX_SHIPS = 4_096;
    /** A recovery grant lasts at least this many physics steps, so the depenetration that follows can be seen. */
    public static final int MIN_RECOVERY_STEPS = 20;
    /** Consecutive steps a ship must be seen with no contact for a recovery grant to end early. */
    public static final int SETTLE_STEPS = 10;
    /** A recovery grant ends at the latest this many simulation ticks after it was granted. */
    public static final long MAX_RECOVERY_TICKS = 200;
    /** The closing-speed tolerance of a recovery grant, m/s: depenetration, not a ram by a third body. */
    public static final double RECOVERY_TOLERANCE = 12.0;
    /** The closing-speed tolerance of a pad, pylon or clamp, m/s (a 4 m drop is 8.9 m/s). */
    public static final double SUPPORT_TOLERANCE = 10.0;
    /** The closing-speed tolerance of a controlled approach (bay recovery, tractor DOCK), m/s. */
    public static final double CONTROLLED_TOLERANCE = 5.0;
    /**
     * Issue #664 section 3.2: a controlled contact (bay recovery, tractor DOCK) must also be aligned. The two ships'
     * up axes may differ by at most this many degrees; heading is free, as a craft may be docked turned.
     */
    public static final double CONTROLLED_TILT_DEGREES = 30.0;

    /** Which bodies a grant covers, besides its own ship. */
    public sealed interface Scope permits AnyBody, World, Ship {
        /** @param other the other participant, empty for terrain @return whether this scope covers it */
        boolean covers(Optional<ShipKey> other);
    }

    /** Any other body, ship or world. */
    public record AnyBody() implements Scope {
        @Override
        public boolean covers(Optional<ShipKey> other) {
            return true;
        }
    }

    /** The world's blocks only. */
    public record World() implements Scope {
        @Override
        public boolean covers(Optional<ShipKey> other) {
            return other.isEmpty();
        }
    }

    /** One named ship only. */
    public record Ship(ShipKey other) implements Scope {
        public Ship {
            Objects.requireNonNull(other, "other");
        }

        @Override
        public boolean covers(Optional<ShipKey> body) {
            return body.isPresent() && body.get().equals(other);
        }
    }

    /**
     * One grant.
     *
     * @param ship the ship it protects
     * @param scope which other bodies
     * @param cause what granted it; its kind is the classification
     * @param tolerance the closing-speed tolerance, m/s
     * @param grantedTick the simulation tick it was granted
     * @param untilTick the simulation tick it ends at the latest (exclusive)
     */
    public record Grant(ShipKey ship, Scope scope, ContactAuthorization.Cause cause, double tolerance,
            long grantedTick, long untilTick) {
        public Grant {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(cause, "cause");
            if (cause == ContactAuthorization.Cause.NONE || !Double.isFinite(tolerance) || tolerance < 0
                    || untilTick <= grantedTick || scope instanceof Ship named && named.other().equals(ship)) {
                throw new IllegalArgumentException("invalid contact authorization grant");
            }
        }

        boolean live(long tick) {
            return tick < untilTick;
        }
    }

    private static final class Held {
        final List<Grant> grants = new ArrayList<>(2);
        /** Physics steps seen since the latest recovery or support grant, and how many of the latest were clear. */
        int stepsSinceRecovery;
        int quietSteps;
    }

    private final Map<ShipKey, Held> held = new HashMap<>();
    private long granted;
    private long refused;
    private long ended;

    /**
     * Grant a soft contact. A grant of the same cause and scope for the same ship replaces the earlier one.
     *
     * @param ship the ship
     * @param scope which other bodies
     * @param cause what grants it
     * @param tolerance the closing-speed tolerance, m/s
     * @param now the simulation tick
     * @param durationTicks how long it lasts at the latest
     * @return whether it was recorded (false only at {@link #MAX_SHIPS})
     */
    public boolean grant(ShipKey ship, Scope scope, ContactAuthorization.Cause cause, double tolerance, long now,
            long durationTicks) {
        Grant grant = new Grant(ship, scope, cause, tolerance, now, Math.addExact(now, Math.max(1, durationTicks)));
        Held entry = held.get(ship);
        if (entry == null) {
            if (held.size() >= MAX_SHIPS) {
                purge(now);
            }
            if (held.size() >= MAX_SHIPS) {
                refused++;
                return false;
            }
            entry = new Held();
            held.put(ship, entry);
        }
        entry.grants.removeIf(existing -> !existing.live(now)
                || existing.cause() == cause && existing.scope().equals(scope));
        if (entry.grants.size() >= MAX_GRANTS_PER_SHIP) {
            Grant soonest = entry.grants.get(0);
            for (Grant existing : entry.grants) {
                if (existing.untilTick() < soonest.untilTick()) {
                    soonest = existing;
                }
            }
            entry.grants.remove(soonest);
        }
        entry.grants.add(grant);
        if (cause.kind() != ContactAuthorization.Kind.CONTROLLED) {
            entry.stepsSinceRecovery = 0;
            entry.quietSteps = 0;
        }
        granted++;
        return true;
    }

    /**
     * Grant unless a live grant of the same cause and scope already exists: what A2 reports every step (an overlap,
     * a teleport) can start a grant but never keep it alive past its horizon.
     *
     * @return whether a new grant was recorded
     */
    public boolean grantIfAbsent(ShipKey ship, Scope scope, ContactAuthorization.Cause cause, double tolerance,
            long now, long durationTicks) {
        Held entry = held.get(ship);
        if (entry != null && entry.grants.stream().anyMatch(existing -> existing.live(now)
                && existing.cause() == cause && existing.scope().equals(scope))) {
            return false;
        }
        return grant(ship, scope, cause, tolerance, now, durationTicks);
    }

    /**
     * A recovery grant for any body, with the default tolerance and horizon.
     *
     * @param ship the ship
     * @param cause a cause whose kind is {@code RECOVERY}
     * @param now the simulation tick
     * @return whether it was recorded
     */
    public boolean recover(ShipKey ship, ContactAuthorization.Cause cause, long now) {
        if (cause.kind() != ContactAuthorization.Kind.RECOVERY) {
            throw new IllegalArgumentException(cause + " is not a recovery cause");
        }
        return grant(ship, new AnyBody(), cause, RECOVERY_TOLERANCE, now, MAX_RECOVERY_TICKS);
    }

    /**
     * End every grant of one cause for one ship (a clamp released, a bay cleared, a tractor leaving DOCK).
     *
     * @param ship the ship
     * @param cause the cause
     */
    public void revoke(ShipKey ship, ContactAuthorization.Cause cause) {
        Held entry = held.get(ship);
        if (entry != null && entry.grants.removeIf(grant -> grant.cause() == cause)) {
            ended++;
            if (entry.grants.isEmpty()) {
                held.remove(ship);
            }
        }
    }

    /**
     * End one ship's grant of one cause for one scope (one tractor link's target).
     *
     * @param ship the ship
     * @param cause the cause
     * @param scope the scope
     */
    public void revoke(ShipKey ship, ContactAuthorization.Cause cause, Scope scope) {
        Held entry = held.get(ship);
        if (entry != null && entry.grants.removeIf(grant -> grant.cause() == cause && grant.scope().equals(scope))) {
            ended++;
            if (entry.grants.isEmpty()) {
                held.remove(ship);
            }
        }
    }

    /** @param ship a ship that retired: every grant it holds ends */
    public void forget(ShipKey ship) {
        if (held.remove(ship) != null) {
            ended++;
        }
    }

    /**
     * One physics step was observed for a ship that holds a recovery grant: count it toward ending the grant by
     * observed state. Called by the episode book with the poses it judges separation from.
     *
     * @param ship the ship
     * @param touching whether the ship was in contact with anything at that step
     * @param now the simulation tick
     */
    public void stepObserved(ShipKey ship, boolean touching, long now) {
        Held entry = held.get(ship);
        if (entry == null) {
            return;
        }
        if (entry.grants.removeIf(grant -> !grant.live(now))) {
            ended++;
        }
        entry.stepsSinceRecovery++;
        entry.quietSteps = touching ? 0 : entry.quietSteps + 1;
        // Seen clear of everything: a recovery has settled, and a ship off her pad or clamps has left them. Grants
        // from a controlled approach are refreshed or revoked by their producers.
        if (entry.stepsSinceRecovery >= MIN_RECOVERY_STEPS && entry.quietSteps >= SETTLE_STEPS
                && entry.grants.removeIf(grant -> grant.cause().kind() == ContactAuthorization.Kind.RECOVERY
                        || grant.cause().kind() == ContactAuthorization.Kind.SUPPORTED)) {
            ended++;
        }
        if (entry.grants.isEmpty()) {
            held.remove(ship);
        }
    }

    private void purge(long now) {
        held.values().removeIf(entry -> {
            entry.grants.removeIf(grant -> !grant.live(now));
            return entry.grants.isEmpty();
        });
    }

    /** @return whether any ship holds a grant (so the book can skip the settle pass) */
    public boolean isEmpty() {
        return held.isEmpty();
    }

    /** @return the ships holding a grant, for the bounded settle pass */
    public java.util.Set<ShipKey> ships() {
        return java.util.Collections.unmodifiableSet(held.keySet());
    }

    /**
     * Classify a contact that is about to open an episode.
     *
     * @param a participant A
     * @param b participant B, empty for terrain
     * @param closingSpeed the closing speed at first contact, m/s
     * @param now the simulation tick
     * @return the decision to store on the episode
     */
    public ContactAuthorization classify(ShipKey a, Optional<ShipKey> b, double closingSpeed, long now) {
        return classify(a, b, closingSpeed, java.util.OptionalDouble.empty(), now);
    }

    /**
     * Classify a contact that is about to open an episode, knowing how far the two ships' up axes differ.
     *
     * @param a participant A
     * @param b participant B, empty for terrain
     * @param closingSpeed the closing speed at first contact, m/s
     * @param tiltDegrees the angle between the two ships' up axes, empty when not measured (terrain, or unknown):
     *     a {@code CONTROLLED} grant then does not apply, because a dock it cannot see aligned is not a dock
     * @param now the simulation tick
     * @return the decision to store on the episode
     */
    public ContactAuthorization classify(ShipKey a, Optional<ShipKey> b, double closingSpeed,
            java.util.OptionalDouble tiltDegrees, long now) {
        double speed = Double.isFinite(closingSpeed) ? Math.abs(closingSpeed) : Double.MAX_VALUE;
        boolean aligned = tiltDegrees.isPresent() && Double.isFinite(tiltDegrees.getAsDouble())
                && tiltDegrees.getAsDouble() <= CONTROLLED_TILT_DEGREES;
        Grant within = null;
        Grant over = null;
        for (Grant grant : applicable(a, b, now)) {
            boolean inTolerance = speed <= grant.tolerance()
                    && (grant.cause().kind() != ContactAuthorization.Kind.CONTROLLED || aligned);
            if (inTolerance) {
                if (within == null || preferred(grant, within)) {
                    within = grant;
                }
            } else if (over == null || grant.tolerance() > over.tolerance()) {
                over = grant;
            }
        }
        double recorded = Double.isFinite(closingSpeed) ? Math.abs(closingSpeed) : 0;
        if (within != null) {
            return new ContactAuthorization(within.cause().kind(), within.cause(), within.tolerance(), recorded,
                    false);
        }
        if (over != null) {
            return new ContactAuthorization(ContactAuthorization.Kind.IMPACT, over.cause(), over.tolerance(),
                    recorded, true);
        }
        return ContactAuthorization.impact(recorded);
    }

    /**
     * A producer's own {@code CONTROLLED} grant, met level and within its tolerance, names the contact more
     * exactly than a broad settling grant the ship also holds, so it wins over a wider {@code RECOVERY}; between
     * grants of one standing the wider tolerance wins.
     */
    private static boolean preferred(Grant candidate, Grant current) {
        boolean candidateControlled = candidate.cause().kind() == ContactAuthorization.Kind.CONTROLLED;
        boolean currentControlled = current.cause().kind() == ContactAuthorization.Kind.CONTROLLED;
        if (candidateControlled != currentControlled) {
            return candidateControlled;
        }
        return candidate.tolerance() > current.tolerance();
    }

    /**
     * @param ship a ship
     * @param now the simulation tick
     * @return the grants it holds now
     */
    public List<Grant> grantsOf(ShipKey ship, long now) {
        Held entry = held.get(ship);
        if (entry == null) {
            return List.of();
        }
        entry.grants.removeIf(grant -> !grant.live(now));
        if (entry.grants.isEmpty()) {
            held.remove(ship);
            return List.of();
        }
        return List.copyOf(entry.grants);
    }

    /** @return granted, refused, ended counters */
    public long[] counters() {
        return new long[] {granted, refused, ended};
    }

    private List<Grant> applicable(ShipKey a, Optional<ShipKey> b, long now) {
        List<Grant> found = new ArrayList<>();
        for (Grant grant : grantsOf(a, now)) {
            if (grant.scope().covers(b)) {
                found.add(grant);
            }
        }
        if (b.isPresent()) {
            for (Grant grant : grantsOf(b.get(), now)) {
                if (grant.scope().covers(Optional.of(a))) {
                    found.add(grant);
                }
            }
        }
        return found;
    }
}
