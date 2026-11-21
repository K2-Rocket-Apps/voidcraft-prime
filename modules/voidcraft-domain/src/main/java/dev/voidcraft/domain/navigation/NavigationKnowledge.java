package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What each ship's navigation charts know (ADR-0169 D4): the knower is the ship, so every officer at her Helm, her
 * Captain and any automation flying her read one set of charts, and a crew that changes ships changes charts.
 *
 * <p>A ship knows a destination at the higher of its public level (what every chart starts with, from the charts
 * file) and what she has raised it to herself, by surveying it ({@link NavigationSurvey}) or by an operator. Levels
 * only rise. A lane is charted for a ship that has surveyed either of its systems, as a survey sees the lanes out of
 * a system; its own features need the lane itself surveyed.
 *
 * <p><b>Kept across content changes.</b> An entry names a key, and a key the catalog no longer holds is kept, not
 * dropped: content that comes back finds the ship's charts as they were, as the registry's quarantine does
 * (ADR-0025 D5). Bounded: at most {@link #MAX_KNOWERS} ships and {@link #MAX_ENTRIES} entries in all; a raise past
 * either is refused and counted, never silently dropped.
 *
 * <p>Thread ownership: the server thread.
 */
public final class NavigationKnowledge {

    /** The most ships with charts of their own. */
    public static final int MAX_KNOWERS = 4_096;

    /** The most entries over every ship. */
    public static final int MAX_ENTRIES = 262_144;

    /** One raised level, as a save holds it. */
    public record Entry(ShipKey ship, CelestialKey key, ChartLevel level) {
        public Entry {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(level, "level");
            if (level == ChartLevel.UNCHARTED) {
                throw new IllegalArgumentException("an entry raises a level; uncharted is no entry");
            }
        }
    }

    private final Map<ShipKey, Map<CelestialKey, ChartLevel>> books = new LinkedHashMap<>();
    private final Map<ShipKey, Long> revisions = new HashMap<>();
    private int entries;
    private long refused;
    private long version;

    /**
     * What one ship knows of one destination.
     *
     * @param ship the ship
     * @param destination the destination
     * @return its level
     */
    public ChartLevel levelOf(ShipKey ship, Destination destination) {
        return destination.publicLevel().max(raised(ship, destination.key()));
    }

    /**
     * What one ship knows of one lane.
     *
     * @param ship the ship
     * @param lane the lane
     * @param catalog the catalog its systems are in
     * @return its level
     */
    public ChartLevel levelOf(ShipKey ship, Lane lane, NavigationCatalog catalog) {
        ChartLevel level = lane.publicLevel().max(raised(ship, lane.key()));
        if (level == ChartLevel.UNCHARTED && (surveyed(ship, lane.from(), catalog)
                || surveyed(ship, lane.to(), catalog))) {
            level = ChartLevel.CHARTED;
        }
        return level;
    }

    private boolean surveyed(ShipKey ship, CelestialKey system, NavigationCatalog catalog) {
        return catalog.destination(system).map(destination -> levelOf(ship, destination))
                .filter(level -> level == ChartLevel.SURVEYED).isPresent();
    }

    private ChartLevel raised(ShipKey ship, CelestialKey key) {
        Map<CelestialKey, ChartLevel> book = books.get(Objects.requireNonNull(ship, "ship"));
        return book == null ? ChartLevel.UNCHARTED : book.getOrDefault(Objects.requireNonNull(key, "key"),
                ChartLevel.UNCHARTED);
    }

    /**
     * Raises one ship's level of one key. A lower level than she already has changes nothing.
     *
     * @param ship the ship
     * @param key a destination or lane key
     * @param level the level she now has
     * @return whether anything changed; false too when the raise was refused at a cap
     */
    public boolean raise(ShipKey ship, CelestialKey key, ChartLevel level) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(level, "level");
        if (level == ChartLevel.UNCHARTED) {
            return false;
        }
        Map<CelestialKey, ChartLevel> book = books.get(ship);
        if (book == null) {
            if (books.size() >= MAX_KNOWERS) {
                refused++;
                return false;
            }
            book = new HashMap<>();
        }
        ChartLevel had = book.get(key);
        if (had != null && had.atLeast(level)) {
            return false;
        }
        if (had == null) {
            if (entries >= MAX_ENTRIES) {
                refused++;
                return false;
            }
            entries++;
        }
        book.put(key, level);
        books.putIfAbsent(ship, book);
        revisions.merge(ship, 1L, Long::sum);
        version++;
        return true;
    }

    /**
     * Forgets one ship's charts: she has retired (destroyed or removed), so nothing will read them again. This is
     * what bounds the books by ships that exist rather than by every ship that ever did.
     *
     * @param ship the ship
     * @return whether she had any
     */
    public boolean forget(ShipKey ship) {
        Map<CelestialKey, ChartLevel> book = books.remove(Objects.requireNonNull(ship, "ship"));
        revisions.remove(ship);
        if (book == null) {
            return false;
        }
        entries -= book.size();
        version++;
        return true;
    }

    /**
     * @param ship a ship
     * @return a counter that changes whenever her charts do; zero for a ship with none
     */
    public long revision(ShipKey ship) {
        return revisions.getOrDefault(Objects.requireNonNull(ship, "ship"), 0L);
    }

    /** @return a counter that changes whenever any ship's charts do, for the save */
    public long version() {
        return version;
    }

    /** @return how many raises were refused at a cap since boot */
    public long refused() {
        return refused;
    }

    /** @return how many entries are held */
    public int entries() {
        return entries;
    }

    /** @return how many ships hold charts */
    public int knowers() {
        return books.size();
    }

    /** @return every entry, for a save */
    public List<Entry> snapshot() {
        List<Entry> snapshot = new ArrayList<>(entries);
        books.forEach((ship, book) -> book.forEach((key, level) -> snapshot.add(new Entry(ship, key, level))));
        return snapshot;
    }

    /**
     * Restores a save's entries over whatever is held.
     *
     * @param saved the entries
     */
    public void restore(List<Entry> saved) {
        for (Entry entry : Objects.requireNonNull(saved, "saved")) {
            raise(entry.ship(), entry.key(), entry.level());
        }
    }
}
