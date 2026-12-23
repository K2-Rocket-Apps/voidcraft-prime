package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.ContactId;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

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

    /** The id the next contact of two bodies gets. */
    ContactId next(Mover one, Mover other) {
        Two two = Two.of(one, other);
        return new ContactId(new BodyId(two.first()), two.second() == 0 ? Optional.empty()
                : Optional.of(new BodyId(two.second())), counts.getOrDefault(two, 0) + 1);
    }

    /** Takes over the contact of two bodies when a step is done. */
    void keep(Touching pair) {
        if (pair.contact != null) {
            Two two = Two.of(pair.one, pair.other);
            live.put(two, pair.contact);
            counts.put(two, pair.contact.id.number());
        }
    }

    /** Ends the contacts of bodies that have been apart for some steps. */
    void age() {
        live.values().forEach(contact -> contact.quiet++);
        live.values().removeIf(contact -> contact.quiet > LiveContact.APART);
    }

    void forget(long body) {
        live.keySet().removeIf(two -> two.has(body));
        counts.keySet().removeIf(two -> two.has(body));
    }
}
