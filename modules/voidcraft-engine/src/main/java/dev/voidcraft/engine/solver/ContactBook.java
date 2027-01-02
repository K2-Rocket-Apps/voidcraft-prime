package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.ContactId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The contacts of a region that have not ended, and how many contacts each two bodies have had. */
final class ContactBook {

    /** Two bodies by number, the lower one first; the ground is 0 and goes second. */
    record Two(long first, long second) {

        static Two of(Mover one, Mover other) {
            long a = one.number();
            long b = other.number();
            return b == 0 || a != 0 && a < b ? new Two(a, b) : new Two(b, a);
        }

        boolean has(long body) {
            return first == body || second == body;
        }
    }

    private final Map<Two, LiveContact> live = new HashMap<>();
    private final Map<Two, Integer> counts = new HashMap<>();

    /** The contact of two bodies, or null. */
    LiveContact get(Mover one, Mover other) {
        return live.get(Two.of(one, other));
    }

    /** Whether two bodies are hooked in each other. */
    boolean hooked(BodyId one, BodyId other) {
        LiveContact contact = live.get(new Two(Math.min(one.value(), other.value()),
                Math.max(one.value(), other.value())));
        return contact != null && contact.hooked();
    }

    /** Whether two bodies touch, or did a moment ago. */
    boolean has(Two two) {
        return live.containsKey(two);
    }

    LiveContact get(Two two) {
        return live.get(two);
    }

    Set<Two> pairs() {
        return live.keySet();
    }

    /** The pairs that have had a contact, and how many each had. */
    Set<Two> counted() {
        return counts.keySet();
    }

    int count(Two two) {
        return counts.get(two);
    }

    void counted(Two two, int contacts) {
        counts.put(two, contacts);
    }

    /** The id the next contact of two bodies gets. */
    ContactId next(Mover one, Mover other) {
        return next(Two.of(one, other));
    }

    /** The same by number; the ground is 0. */
    ContactId next(long one, long other) {
        return next(other == 0 || one != 0 && one < other ? new Two(one, other) : new Two(other, one));
    }

    private ContactId next(Two two) {
        return new ContactId(new BodyId(two.first()), two.second() == 0 ? Optional.empty()
                : Optional.of(new BodyId(two.second())), counts.getOrDefault(two, 0) + 1);
    }

    /** Takes over a contact when a step is done, or when it was read back. */
    void keep(LiveContact contact) {
        Two two = new Two(contact.id.first().value(), contact.id.second().map(BodyId::value).orElse(0L));
        live.put(two, contact);
        counts.put(two, contact.id.number());
    }

    /** Whether a body touches the ground, or did a moment ago. */
    boolean onGround(long body) {
        return live.keySet().stream().anyMatch(two -> two.has(body) && two.second() == 0);
    }

    /** Whether a body only lies against another one, or did a moment ago, and no hook holds the two. */
    boolean liesLoose(long body) {
        return live.entrySet().stream().anyMatch(entry -> entry.getKey().has(body) && !entry.getValue().hooked());
    }

    /** The bodies that touch a body, or did a moment ago. The ground is not among them. */
    List<Long> beside(long body) {
        List<Long> beside = new ArrayList<>();
        for (Two two : live.keySet()) {
            if (two.has(body) && two.second() != 0) {
                beside.add(two.first() == body ? two.second() : two.first());
            }
        }
        Collections.sort(beside);
        return beside;
    }

    /**
     * Ends the contacts of bodies that have been apart for some steps.
     *
     * @param idle bodies nothing worked on in this step; what lies between two of them stays as it is
     */
    void age(Set<Long> idle) {
        live.forEach((two, contact) -> contact.quiet += idle.contains(two.first())
                && (two.second() == 0 || idle.contains(two.second())) ? 0 : 1);
        live.values().removeIf(contact -> contact.quiet > LiveContact.APART);
    }

    void forget(long body) {
        live.keySet().removeIf(two -> two.has(body));
        counts.keySet().removeIf(two -> two.has(body));
    }
}
