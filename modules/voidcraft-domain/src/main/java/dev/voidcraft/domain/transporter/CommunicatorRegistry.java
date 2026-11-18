package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Which communicator is paired with whom and which ship (ADR-0152 Amendment 8, plan section 9.1). The registry is the
 * authority: an item only carries a sealed copy of its entry, as a hint for the holder's display. Revoking bumps the
 * entry's epoch, so every copy made before it names nothing; a destroyed home ship marks its entries orphaned, kept for
 * the audit trail. Server thread only; {@link #entries} and {@link #restore} are what a store saves and loads.
 */
public final class CommunicatorRegistry {

    /** The most communicators one player may pair. */
    public static final int MAX_PER_PLAYER = 8;

    /**
     * One communicator's pairing.
     *
     * @param id its id
     * @param holder the player it is paired to
     * @param home the ship it beams them back to
     * @param epoch bumped on every revocation
     * @param active whether it is paired now
     * @param standingConsent whether the holder agrees in advance to be beamed up by their crew
     * @param emergencyConsent whether the holder may be extracted in an emergency without a prompt (D-09: on)
     * @param orphaned whether its home ship was destroyed
     */
    public record Pairing(long id, UUID holder, ShipKey home, long epoch, boolean active, boolean standingConsent,
            boolean emergencyConsent, boolean orphaned) {

        public Pairing {
            Objects.requireNonNull(holder, "holder");
            Objects.requireNonNull(home, "home");
            if (id <= 0 || epoch < 0) {
                throw new IllegalArgumentException("a pairing's id is positive and its epoch not negative");
            }
        }
    }

    private final Map<Long, Pairing> pairings = new LinkedHashMap<>();
    private long nextId = 1;
    private long revision;

    /**
     * Pairs a communicator to its holder and a home ship.
     *
     * @param holder the player
     * @param home the ship
     * @return the new pairing, or empty when they already pair the most communicators
     */
    public Optional<Pairing> pair(UUID holder, ShipKey home) {
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(home, "home");
        if (pairingsOf(holder).stream().filter(pairing -> !pairing.orphaned()).count() >= MAX_PER_PLAYER) {
            return Optional.empty();
        }
        Pairing pairing = new Pairing(nextId++, holder, home, 0, true, false, true, false);
        pairings.put(pairing.id(), pairing);
        revision++;
        return Optional.of(pairing);
    }

    /**
     * Pairs an existing communicator again, to its holder's ship of choice; its old copies name nothing.
     *
     * @param id the communicator
     * @param holder the player holding it, who must already be its holder
     * @param home the ship
     * @return the new pairing, empty when the id is unknown or it belongs to someone else. A refusal writes nothing,
     *         so the epoch a seal was made from stays as it was.
     */
    public Optional<Pairing> repair(long id, UUID holder, ShipKey home) {
        Pairing old = pairings.get(id);
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(home, "home");
        if (old == null || !old.holder().equals(holder)) {
            return Optional.empty();
        }
        Pairing pairing = new Pairing(id, holder, home, old.epoch() + 1, true, old.standingConsent(),
                old.emergencyConsent(), false);
        pairings.put(id, pairing);
        revision++;
        return Optional.of(pairing);
    }

    /**
     * Revokes a communicator: by the Captain, the transporter crew, the holder, or a crew or side change.
     *
     * @param id the communicator
     * @return whether it was paired
     */
    public boolean revoke(long id) {
        Pairing old = pairings.get(id);
        if (old == null || !old.active()) {
            return false;
        }
        pairings.put(id, new Pairing(id, old.holder(), old.home(), old.epoch() + 1, false, old.standingConsent(),
                old.emergencyConsent(), old.orphaned()));
        revision++;
        return true;
    }

    /**
     * Revokes every communicator a player holds for a ship: they left her crew or her side.
     *
     * @param holder the player
     * @param home the ship
     * @return how many were revoked
     */
    public int revokeAll(UUID holder, ShipKey home) {
        int revoked = 0;
        for (Pairing pairing : List.copyOf(pairings.values())) {
            if (pairing.holder().equals(holder) && pairing.home().equals(home) && revoke(pairing.id())) {
                revoked++;
            }
        }
        return revoked;
    }

    /**
     * @param id the communicator
     * @param standing standing consent
     * @param emergency emergency consent
     * @return whether it is paired
     */
    public boolean setConsent(long id, boolean standing, boolean emergency) {
        Pairing old = pairings.get(id);
        if (old == null || !old.active()) {
            return false;
        }
        pairings.put(id, new Pairing(id, old.holder(), old.home(), old.epoch(), true, standing, emergency,
                old.orphaned()));
        revision++;
        return true;
    }

    /** @param home a ship destroyed: her communicators are orphaned, not deleted */
    public void orphan(ShipKey home) {
        for (Pairing pairing : List.copyOf(pairings.values())) {
            if (pairing.home().equals(home) && !pairing.orphaned()) {
                pairings.put(pairing.id(), new Pairing(pairing.id(), pairing.holder(), pairing.home(),
                        pairing.epoch(), pairing.active(), pairing.standingConsent(), pairing.emergencyConsent(),
                        true));
                revision++;
            }
        }
    }

    /**
     * What a communicator in a player's hand is worth: its entry, when it is paired to them, at this epoch, to a ship
     * that still stands.
     *
     * @param id the id its item names
     * @param epoch the epoch its item names
     * @param holder the player holding it
     * @return the pairing, empty for a revoked, foreign, stale, orphaned or forged one
     */
    public Optional<Pairing> verify(long id, long epoch, UUID holder) {
        Pairing pairing = pairings.get(id);
        if (pairing == null || !pairing.active() || pairing.orphaned() || pairing.epoch() != epoch
                || !pairing.holder().equals(holder)) {
            return Optional.empty();
        }
        return Optional.of(pairing);
    }

    /**
     * @param id a communicator
     * @return its entry, whatever its state
     */
    public Optional<Pairing> find(long id) {
        return Optional.ofNullable(pairings.get(id));
    }

    /**
     * @param holder a player
     * @return their active pairings
     */
    public List<Pairing> pairingsOf(UUID holder) {
        List<Pairing> found = new ArrayList<>();
        for (Pairing pairing : pairings.values()) {
            if (pairing.holder().equals(holder) && pairing.active()) {
                found.add(pairing);
            }
        }
        return found;
    }

    /**
     * @param home a ship
     * @return the active, unorphaned pairings to her: her crew's signals
     */
    public List<Pairing> crewOf(ShipKey home) {
        List<Pairing> found = new ArrayList<>();
        for (Pairing pairing : pairings.values()) {
            if (pairing.home().equals(home) && pairing.active() && !pairing.orphaned()) {
                found.add(pairing);
            }
        }
        return found;
    }

    /** @return every entry, for a store */
    public Collection<Pairing> entries() {
        return List.copyOf(pairings.values());
    }

    /** @return bumped by every change, so a store knows to save */
    public long revision() {
        return revision;
    }

    /**
     * Loads what a store saved; replaces everything.
     *
     * @param saved the entries
     */
    public void restore(Collection<Pairing> saved) {
        pairings.clear();
        nextId = 1;
        for (Pairing pairing : saved) {
            pairings.put(pairing.id(), pairing);
            nextId = Math.max(nextId, pairing.id() + 1);
        }
        revision++;
    }
}
