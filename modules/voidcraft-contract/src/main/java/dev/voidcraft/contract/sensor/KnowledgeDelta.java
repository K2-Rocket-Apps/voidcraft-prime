package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What changed in one observer's contact set between two versions.
 *
 * <p>A removed token carries no reason. Telling a client "this contact was dropped because your
 * role changed" versus "because the target was destroyed" would disclose the target's fate to an
 * observer who no longer has any claim on it, so the removal is bare and the reason stays in the
 * server's audit view.
 *
 * @param baseVersion the version this delta applies to, non-negative
 * @param version the version it produces, greater than {@code baseVersion}
 * @param changed contacts added or updated, unique by token
 * @param removed contacts the observer must forget, unique and disjoint from {@code changed}
 */
public record KnowledgeDelta(
        long baseVersion, long version, List<ContactProjection> changed, List<ContactToken> removed) {

    public KnowledgeDelta {
        Objects.requireNonNull(changed, "changed");
        Objects.requireNonNull(removed, "removed");
        if (baseVersion < 0L) {
            throw new IllegalArgumentException("base version must not be negative");
        }
        if (version <= baseVersion) {
            throw new IllegalArgumentException(
                    "a delta must advance the version: " + baseVersion + " to " + version);
        }
        changed = List.copyOf(changed);
        removed = List.copyOf(removed);
        Set<ContactToken> tokens = new HashSet<>();
        for (ContactProjection contact : changed) {
            if (!tokens.add(contact.token())) {
                throw new IllegalArgumentException("duplicate changed token: " + contact.token());
            }
        }
        for (ContactToken token : removed) {
            if (!tokens.add(token)) {
                throw new IllegalArgumentException(
                        "a token cannot be both changed and removed: " + token);
            }
        }
    }

    /**
     * Whether this delta carries nothing.
     *
     * @return true when no contact changed and none was removed
     */
    public boolean isEmpty() {
        return changed.isEmpty() && removed.isEmpty();
    }
}
