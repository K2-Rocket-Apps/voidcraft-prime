package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What each Helm seat has selected as its navigation target (Issue #283, ADR-0077).
 *
 * <p>Tactical's {@code TargetDesignationRegistry} in NAVIGATION's terms: one selection per seat,
 * replaced rather than accumulated, holding only the seat's own token. It is kept apart from
 * Tactical's designations on purpose — the Helm choosing what to fly toward and Tactical choosing
 * what to shoot are two decisions two officers make, and a shared store would let either change the
 * other's.
 *
 * <p>Bounded by the seated crew: an entry exists only for a seat that selected something, and the
 * composition root clears it when the seat's observer retires, so standing up leaves nothing
 * behind.
 */
public final class NavTargetRegistry {

    private final Map<ObserverId, ContactToken> selections = new LinkedHashMap<>();

    /**
     * Replaces one seat's navigation target.
     *
     * @param observer the seat
     * @param contact its own token for the contact
     */
    public void select(ObserverId observer, ContactToken contact) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(contact, "contact");
        selections.put(observer, contact);
    }

    /**
     * One seat's navigation target.
     *
     * @param observer the seat
     * @return its token, empty when it has selected nothing
     */
    public Optional<ContactToken> of(ObserverId observer) {
        return Optional.ofNullable(selections.get(Objects.requireNonNull(observer, "observer")));
    }

    /**
     * Drops one seat's navigation target.
     *
     * @param observer the seat
     * @return true when there was one to drop
     */
    public boolean clear(ObserverId observer) {
        return selections.remove(Objects.requireNonNull(observer, "observer")) != null;
    }

    /** @return how many seats currently have a navigation target */
    public int size() {
        return selections.size();
    }

    /** @return every seat with a navigation target, in the order they first selected one */
    public List<ObserverId> observers() {
        return List.copyOf(selections.keySet());
    }
}
