package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The rooms a ship's generator named (plan section 7.3, step 4): a ship-local cell inside each named room and its name.
 * The landing-site catalog gives a compartment holding a named cell that name, and every other room DECK n,
 * COMPARTMENT k. A name is the generator's word, never a player's, so it is plain upper-case text of at most
 * {@value #MAX_CHARS} characters, and a ship holds at most {@value #MAX_PER_SHIP}.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipRoomNames {

    /** The longest name, the console view's room label limit. */
    public static final int MAX_CHARS = 32;
    /** The most named rooms a ship holds. */
    public static final int MAX_PER_SHIP = 64;

    /**
     * One named room.
     *
     * @param ship the ship
     * @param cell a ship-local cell inside the room, its air
     * @param name its name
     */
    public record Entry(ShipKey ship, BlockCell cell, String name) {
        public Entry {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(name, "name");
            if (name.isBlank() || name.length() > MAX_CHARS || name.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) {
                throw new IllegalArgumentException("a room name is 1 to " + MAX_CHARS + " printable characters");
            }
        }
    }

    private final Map<ShipKey, Map<BlockCell, String>> names = new HashMap<>();
    private long revision;

    /**
     * Names the room holding a cell; a later name of the same cell replaces it.
     *
     * @param ship the ship
     * @param cell a cell in the room's air
     * @param name its name
     * @return whether it was kept; false when the ship already holds {@value #MAX_PER_SHIP} other names
     */
    public boolean name(ShipKey ship, BlockCell cell, String name) {
        Entry entry = new Entry(ship, cell, name);
        Map<BlockCell, String> ofShip = names.computeIfAbsent(ship, key -> new LinkedHashMap<>());
        if (!ofShip.containsKey(cell) && ofShip.size() >= MAX_PER_SHIP) {
            return false;
        }
        if (!entry.name().equals(ofShip.put(cell, entry.name()))) {
            revision++;
        }
        return true;
    }

    /**
     * @param ship a ship
     * @return her named cells and their names, in the order named
     */
    public Map<BlockCell, String> namesOf(ShipKey ship) {
        return Map.copyOf(names.getOrDefault(ship, Map.of()));
    }

    /**
     * Forgets a ship's names: she was despawned, or her build replaced.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        if (names.remove(ship) != null) {
            revision++;
        }
    }

    /**
     * Puts back what the store saved; called once, before anything is named.
     *
     * @param saved the saved entries
     */
    public void restore(Iterable<Entry> saved) {
        for (Entry entry : saved) {
            name(entry.ship(), entry.cell(), entry.name());
        }
    }

    /** @return every entry, for the store */
    public List<Entry> entries() {
        return names.entrySet().stream().flatMap(ship -> ship.getValue().entrySet().stream()
                .map(cell -> new Entry(ship.getKey(), cell.getKey(), cell.getValue()))).toList();
    }

    /** @return a count that changes whenever a name does, so the store saves only what changed */
    public long revision() {
        return revision;
    }
}
