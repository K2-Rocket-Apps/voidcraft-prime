package dev.voidcraft.persistence.sensor;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One observer's saved knowledge, at the moment it was saved.
 *
 * <p>Ages are stored relative to the save rather than as absolute ticks. A server restart resets
 * the tick counter, and a snapshot full of absolute stamps would restore contacts that appear to
 * have been observed thousands of ticks in the future — which decays to nothing and, worse, decays
 * to nothing silently.
 *
 * @param observer whose knowledge this is
 * @param ship the ship they were crewing when it was saved
 * @param version the knowledge version at save time, non-negative
 * @param contacts the saved contacts, unique by target
 * @param ageTicks each contact's age at save time, parallel to {@code contacts}
 */
public record KnowledgeSnapshot(
        ObserverId observer,
        ShipKey ship,
        long version,
        List<ContactRecord> contacts,
        List<Integer> ageTicks) {

    public KnowledgeSnapshot {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(ageTicks, "ageTicks");
        if (version < 0L) {
            throw new IllegalArgumentException("version must not be negative, got " + version);
        }
        contacts = List.copyOf(contacts);
        ageTicks = List.copyOf(ageTicks);
        if (contacts.size() != ageTicks.size()) {
            throw new IllegalArgumentException(
                    "every saved contact needs an age: " + contacts.size() + " contacts, "
                            + ageTicks.size() + " ages");
        }
        Set<ShipKey> targets = new HashSet<>();
        for (ContactRecord record : contacts) {
            if (!targets.add(record.target())) {
                throw new IllegalArgumentException(
                        "an observer cannot hold two contacts on " + record.target());
            }
        }
        for (int age : ageTicks) {
            if (age < 0) {
                throw new IllegalArgumentException("a saved age must not be negative, got " + age);
            }
        }
    }
}
