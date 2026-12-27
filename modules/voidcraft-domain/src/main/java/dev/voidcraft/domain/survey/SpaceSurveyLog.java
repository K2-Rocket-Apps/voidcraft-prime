package dev.voidcraft.domain.survey;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.survey.SurveyEntry;
import dev.voidcraft.model.survey.SurveyReading;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Every ship's survey log (plan 8.2, ADR-0184 D1): the space objects her instruments have detected or surveyed. Space
 * objects are not ships and have no crew of their own to be hostile, so they are not seat contacts: like her charts
 * (ADR-0169), this is the ship's own knowledge, read by every officer aboard.
 *
 * <p>Bounded twice: rows per ship and rows in all. At either cap a new object is <b>not recorded</b> and is counted;
 * a row already held needs no room, and nothing recorded is ever dropped to make room. {@link #restore} keeps every
 * saved row, even past the caps, as the discovery ledger does.
 *
 * <p>{@link #version} moves when what a file holds would change in substance (a new row, a deeper or changed
 * reading, a ship forgotten); a refresh that only moves a row's last-seen tick does not, so an unchanged sky costs
 * no save. Thread ownership: the server game thread.
 */
public final class SpaceSurveyLog {

    /** The default cap on one ship's rows. */
    public static final int DEFAULT_MAX_PER_SHIP = 512;
    /** The default cap on all rows. */
    public static final int DEFAULT_MAX_ENTRIES = 131_072;

    /** What recording a reading did. */
    public enum Outcome {
        /** A new row. */
        NEW,
        /** The row learned something or changed. */
        DEEPENED,
        /** The row was seen again and only its age moved. */
        REFRESHED,
        /** A new row would not fit, and was not recorded. */
        REFUSED
    }

    /**
     * One row of the whole log, as a snapshot lists it.
     *
     * @param ship whose log
     * @param entry the row
     */
    public record Row(ShipKey ship, SurveyEntry entry) {
        public Row {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(entry, "entry");
        }
    }

    private final int maxPerShip;
    private final int maxEntries;
    private final TreeMap<ShipKey, TreeMap<CelestialKey, SurveyEntry>> byShip =
            new TreeMap<>(Comparator.comparingLong(ShipKey::value));
    private int size;
    private long version;
    private long refused;

    /** A log with the default caps. */
    public SpaceSurveyLog() {
        this(DEFAULT_MAX_PER_SHIP, DEFAULT_MAX_ENTRIES);
    }

    /**
     * @param maxPerShip the most rows one ship holds
     * @param maxEntries the most rows in all
     */
    public SpaceSurveyLog(int maxPerShip, int maxEntries) {
        if (maxPerShip < 1 || maxEntries < 1) {
            throw new IllegalArgumentException("caps must be positive");
        }
        this.maxPerShip = maxPerShip;
        this.maxEntries = maxEntries;
    }

    /**
     * @param ship whose instruments looked
     * @param reading what they read
     * @param tick the server tick
     * @return what happened
     */
    public Outcome record(ShipKey ship, SurveyReading reading, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(reading, "reading");
        TreeMap<CelestialKey, SurveyEntry> log = byShip.get(ship);
        SurveyEntry held = log == null ? null : log.get(reading.object());
        if (held == null) {
            if (size >= maxEntries || log != null && log.size() >= maxPerShip) {
                refused++;
                return Outcome.REFUSED;
            }
            byShip.computeIfAbsent(ship, key -> new TreeMap<>(CelestialKey.TEXT_ORDER))
                    .put(reading.object(), SurveyEntry.first(reading, tick));
            size++;
            version++;
            return Outcome.NEW;
        }
        SurveyEntry merged = held.merge(reading, tick);
        log.put(reading.object(), merged);
        if (merged.reading().equals(held.reading())) {
            return Outcome.REFRESHED;
        }
        version++;
        return Outcome.DEEPENED;
    }

    /**
     * @param ship a ship
     * @param object an object
     * @return her row for it, if she has one
     */
    public Optional<SurveyEntry> entry(ShipKey ship, CelestialKey object) {
        TreeMap<CelestialKey, SurveyEntry> log = byShip.get(Objects.requireNonNull(ship, "ship"));
        return log == null ? Optional.empty() : Optional.ofNullable(log.get(Objects.requireNonNull(object)));
    }

    /**
     * @param ship a ship
     * @return her rows, in key order
     */
    public List<SurveyEntry> entries(ShipKey ship) {
        TreeMap<CelestialKey, SurveyEntry> log = byShip.get(Objects.requireNonNull(ship, "ship"));
        return log == null ? List.of() : List.copyOf(log.values());
    }

    /**
     * A ship retired: her log goes with her.
     *
     * @param ship the ship
     * @return whether she had one
     */
    public boolean forget(ShipKey ship) {
        TreeMap<CelestialKey, SurveyEntry> removed = byShip.remove(Objects.requireNonNull(ship, "ship"));
        if (removed == null) {
            return false;
        }
        size -= removed.size();
        version++;
        return true;
    }

    /** @return every row, ship by ship in key order, then object by object */
    public List<Row> snapshot() {
        List<Row> rows = new ArrayList<>(size);
        for (Map.Entry<ShipKey, TreeMap<CelestialKey, SurveyEntry>> ship : byShip.entrySet()) {
            for (SurveyEntry entry : ship.getValue().values()) {
                rows.add(new Row(ship.getKey(), entry));
            }
        }
        return List.copyOf(rows);
    }

    /**
     * Replaces the log with a saved one; every saved row is kept, past the caps if need be.
     *
     * @param rows the saved rows
     */
    public void restore(List<Row> rows) {
        Objects.requireNonNull(rows, "rows");
        byShip.clear();
        size = 0;
        for (Row row : rows) {
            SurveyEntry previous = byShip.computeIfAbsent(row.ship(), key -> new TreeMap<>(CelestialKey.TEXT_ORDER))
                    .put(row.entry().reading().object(), row.entry());
            if (previous == null) {
                size++;
            }
        }
        version++;
    }

    /** @return a number that moves when a save would hold something different */
    public long version() {
        return version;
    }

    /** @return how many rows there are in all */
    public int size() {
        return size;
    }

    /** @return how many ships hold a log */
    public int ships() {
        return byShip.size();
    }

    /** @return how many new rows the caps have refused since start */
    public long refused() {
        return refused;
    }
}
