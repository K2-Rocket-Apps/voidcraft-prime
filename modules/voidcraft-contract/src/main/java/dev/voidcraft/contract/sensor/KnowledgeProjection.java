package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One observer's whole disclosed contact set at one version.
 *
 * <p>The version is what makes a gap detectable. ADR-0003 puts sensor knowledge in a coalescing
 * stream, so an observer that misses an update is not owed every intermediate value — it is owed
 * the current one — and a client that sees a version jump asks for a scoped resync rather than
 * waiting for an accidental correction.
 *
 * @param version the observer's knowledge version, non-negative and monotonic
 * @param contacts the disclosed contacts, unique by token
 */
public record KnowledgeProjection(long version, List<ContactProjection> contacts) {

    /** The empty set: what an observer with no contacts receives, and what a new observer starts at. */
    public static KnowledgeProjection empty() {
        return new KnowledgeProjection(0L, List.of());
    }

    public KnowledgeProjection {
        Objects.requireNonNull(contacts, "contacts");
        if (version < 0L) {
            throw new IllegalArgumentException("version must not be negative, got " + version);
        }
        contacts = List.copyOf(contacts);
        Set<ContactToken> seen = new HashSet<>();
        for (ContactProjection contact : contacts) {
            if (!seen.add(contact.token())) {
                throw new IllegalArgumentException(
                        "duplicate contact token in one projection: " + contact.token());
            }
        }
    }

    /**
     * This projection with one contact replaced or added, at the next version.
     *
     * @param contact the contact
     * @return the updated projection
     */
    public KnowledgeProjection with(ContactProjection contact) {
        Objects.requireNonNull(contact, "contact");
        List<ContactProjection> next = new ArrayList<>(contacts.size() + 1);
        for (ContactProjection existing : contacts) {
            if (!existing.token().equals(contact.token())) {
                next.add(existing);
            }
        }
        next.add(contact);
        return new KnowledgeProjection(Math.addExact(version, 1L), next);
    }

    /**
     * This projection with one contact removed, at the next version.
     *
     * @param token the contact to remove
     * @return the updated projection, unchanged in content when the token was not held
     */
    public KnowledgeProjection without(ContactToken token) {
        Objects.requireNonNull(token, "token");
        List<ContactProjection> next = new ArrayList<>(contacts.size());
        for (ContactProjection existing : contacts) {
            if (!existing.token().equals(token)) {
                next.add(existing);
            }
        }
        return new KnowledgeProjection(Math.addExact(version, 1L), next);
    }
}
