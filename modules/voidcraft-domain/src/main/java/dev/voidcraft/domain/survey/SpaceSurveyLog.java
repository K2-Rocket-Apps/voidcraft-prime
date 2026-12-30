package dev.voidcraft.domain.survey;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyEntry;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.WarpSurvey;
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
 *
 * <p>It also holds what her instruments read ahead of her in warp (master plan R10): her chart finds, each with the
 * sensor that found it and when ({@link ChartFind}, capped as rows are, a find past a cap refused and counted), and
 * her one survey ahead ({@link WarpSurvey}), kept through a drop-out so a resume goes on from it.
 */
public final class SpaceSurveyLog {

    /** The default cap on one ship's rows. */
    public static final int DEFAULT_MAX_PER_SHIP = 512;
    /** The default cap on all rows. */
    public static final int DEFAULT_MAX_ENTRIES = 131_072;

    /** The default cap on one ship's chart finds. */
    public static final int DEFAULT_MAX_FINDS_PER_SHIP = 256;
    /** The default cap on all chart finds. */
    public static final int DEFAULT_MAX_FINDS = 32_768;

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

    /**
     * One chart find of the whole log, as a snapshot lists it.
     *
     * @param ship whose log
     * @param find the find
     */
    public record FindRow(ShipKey ship, ChartFind find) {
        public FindRow {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(find, "find");
        }
    }

    /**
     * One ship's survey ahead, as a snapshot lists it.
     *
     * @param ship whose
     * @param survey the survey
     */
    public record SurveyRow(ShipKey ship, WarpSurvey survey) {
        public SurveyRow {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(survey, "survey");
        }
    }

    private final TreeMap<ShipKey, List<ChartFind>> findsByShip =
            new TreeMap<>(Comparator.comparingLong(ShipKey::value));
    private final TreeMap<ShipKey, WarpSurvey> ahead = new TreeMap<>(Comparator.comparingLong(ShipKey::value));
    private int findCount;
    private long refusedFinds;
    private final int maxPerShip;
    private final int maxEntries;
    private final int maxFindsPerShip;
    private final int maxFinds;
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
        this.maxFindsPerShip = DEFAULT_MAX_FINDS_PER_SHIP;
        this.maxFinds = DEFAULT_MAX_FINDS;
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
        Objects.requireNonNull(ship, "ship");
        TreeMap<CelestialKey, SurveyEntry> removed = byShip.remove(ship);
        List<ChartFind> finds = findsByShip.remove(ship);
        WarpSurvey survey = ahead.remove(ship);
        if (removed == null && finds == null && survey == null) {
            return false;
        }
        if (removed != null) {
            size -= removed.size();
        }
        if (finds != null) {
            findCount -= finds.size();
        }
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
     * Replaces the log with a saved one; every saved row is kept, past the caps if need be. No chart finds and no
     * survey ahead.
     *
     * @param rows the saved rows
     */
    public void restore(List<Row> rows) {
        restore(rows, List.of(), List.of());
    }

    /**
     * Replaces the log with a saved one, its chart finds and surveys ahead with it; all kept, past the caps if need be.
     *
     * @param rows the saved rows
     * @param finds the saved chart finds, in the order they were made
     * @param surveys the saved surveys ahead, one a ship
     */
    public void restore(List<Row> rows, List<FindRow> finds, List<SurveyRow> surveys) {
        Objects.requireNonNull(finds, "finds");
        Objects.requireNonNull(surveys, "surveys");
        findsByShip.clear();
        ahead.clear();
        findCount = 0;
        for (FindRow row : finds) {
            findsByShip.computeIfAbsent(row.ship(), key -> new ArrayList<>()).add(row.find());
            findCount++;
        }
        for (SurveyRow row : surveys) {
            ahead.put(row.ship(), row.survey());
        }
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

    /**
     * A chart her instruments raised ahead of her in warp.
     *
     * @param ship whose log
     * @param find the find
     * @return {@link Outcome#NEW}, or {@link Outcome#REFUSED} past a cap
     */
    public Outcome recordFind(ShipKey ship, ChartFind find) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(find, "find");
        List<ChartFind> held = findsByShip.get(ship);
        if (findCount >= maxFinds || held != null && held.size() >= maxFindsPerShip) {
            refusedFinds++;
            return Outcome.REFUSED;
        }
        findsByShip.computeIfAbsent(ship, key -> new ArrayList<>()).add(find);
        findCount++;
        version++;
        return Outcome.NEW;
    }

    /**
     * @param ship a ship
     * @return her chart finds, in the order they were made
     */
    public List<ChartFind> finds(ShipKey ship) {
        List<ChartFind> held = findsByShip.get(Objects.requireNonNull(ship, "ship"));
        return held == null ? List.of() : List.copyOf(held);
    }

    /**
     * @param ship a ship
     * @return her survey ahead, while she holds one
     */
    public Optional<WarpSurvey> warpSurvey(ShipKey ship) {
        return Optional.ofNullable(ahead.get(Objects.requireNonNull(ship, "ship")));
    }

    /**
     * Holds her survey ahead, replacing any other.
     *
     * @param ship a ship
     * @param survey her survey
     */
    public void putWarpSurvey(ShipKey ship, WarpSurvey survey) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(survey, "survey");
        if (!survey.equals(ahead.put(ship, survey))) {
            version++;
        }
    }

    /** @return every chart find, ship by ship in key order, then in the order made */
    public List<FindRow> findSnapshot() {
        List<FindRow> rows = new ArrayList<>(findCount);
        for (Map.Entry<ShipKey, List<ChartFind>> ship : findsByShip.entrySet()) {
            for (ChartFind find : ship.getValue()) {
                rows.add(new FindRow(ship.getKey(), find));
            }
        }
        return List.copyOf(rows);
    }

    /** @return every survey ahead, ship by ship in key order */
    public List<SurveyRow> surveySnapshot() {
        List<SurveyRow> rows = new ArrayList<>(ahead.size());
        ahead.forEach((ship, survey) -> rows.add(new SurveyRow(ship, survey)));
        return List.copyOf(rows);
    }

    /** @return how many chart finds are held */
    public int findCount() {
        return findCount;
    }

    /** @return how many chart finds the caps have refused since start */
    public long refusedFinds() {
        return refusedFinds;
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
