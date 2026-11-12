package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The landing sites of a realized station or derelict (plan section 8, mode 5; ADR-0152 Amendment 22): the same rule
 * as a ship's site catalog run over the structure's world blocks. A site is a floor cell a person may stand on with two
 * clear cells above it, inside the structure's sphere, on a two-block grid. The nearest the centre are kept, at least
 * {@link #SEPARATION} apart, at most {@link #MAX_SITES}. A catalog is built only for a station a console asks about,
 * only once the station is built and resident, within {@link #PROBES_PER_TICK} block reads a tick across all of them,
 * and again every {@link #REFRESH_TICKS} while asked; one nobody asks about for {@link #FORGET_TICKS} is forgotten.
 * Every site is checked again against the world at ENERGIZE and at the commit. Game thread only.
 */
public final class StationSiteCatalog {

    /** Block reads a tick, across every station being catalogued. */
    public static final int PROBES_PER_TICK = 4_096;
    /** The most sites a station's catalog keeps: the console's rows. */
    public static final int MAX_SITES = 32;
    /** The least distance between two kept sites, metres. */
    public static final double SEPARATION = 3.0;
    /** How long a built catalog stands before a station still asked about is catalogued again: ten seconds. */
    public static final long REFRESH_TICKS = 200;
    /** How long a station nobody asks about is kept: thirty seconds. */
    public static final long FORGET_TICKS = 600;
    /** The grid sites stand on, blocks. */
    public static final int GRID = 2;
    /** The most candidate floors a scan collects before it picks. */
    static final int CANDIDATES = 4_096;

    /**
     * One landing site.
     *
     * @param id its id in this catalog, 0 to {@link #MAX_SITES} - 1
     * @param floor the world cell a person stands on top of
     */
    public record Site(int id, BlockCell floor) {

        public Site {
            Objects.requireNonNull(floor, "floor");
        }
    }

    /**
     * A station's sites from one scan.
     *
     * @param station the station
     * @param revision which scan, from 1
     * @param sites the sites, nearest the centre first
     */
    public record Catalog(CelestialKey station, int revision, List<Site> sites) {

        public Catalog {
            Objects.requireNonNull(station, "station");
            sites = List.copyOf(sites);
        }

        /**
         * @param id a site's id
         * @return the site, if this catalog has it
         */
        public Optional<Site> site(int id) {
            return id >= 0 && id < sites.size() ? Optional.of(sites.get(id)) : Optional.empty();
        }
    }

    private final TransportStations world;
    private final Map<CelestialKey, Entry> entries = new LinkedHashMap<>();
    private long probes;

    /** @param world the stations and their blocks */
    public StationSiteCatalog(TransportStations world) {
        this.world = Objects.requireNonNull(world, "world");
    }

    /**
     * Asks for a station's sites, now and for {@link #FORGET_TICKS} after.
     *
     * @param station the station
     * @param tick the server tick
     * @return its last built catalog, if any
     */
    public Optional<Catalog> request(TransportStations.Station station, long tick) {
        Objects.requireNonNull(station, "station");
        Entry entry = entries.computeIfAbsent(station.key(), key -> new Entry(station));
        entry.station = station;
        entry.asked = tick;
        return Optional.ofNullable(entry.built);
    }

    /**
     * @param station a station
     * @return its last built catalog, without asking for it
     */
    public Optional<Catalog> catalogOf(CelestialKey station) {
        Entry entry = entries.get(Objects.requireNonNull(station, "station"));
        return entry == null ? Optional.empty() : Optional.ofNullable(entry.built);
    }

    /**
     * Forgets what nobody asks about, begins the scans that are due and advances them within the budget.
     *
     * @param tick the server tick
     */
    public void tick(long tick) {
        entries.values().removeIf(entry -> tick - entry.asked > FORGET_TICKS);
        int budget = PROBES_PER_TICK;
        for (Entry entry : entries.values()) {
            if (budget <= 0) {
                break;
            }
            if (!world.ready(entry.station)) {
                // Not built, or its chunks not resident: nothing is read, and a scan under way starts over.
                entry.scan = null;
                continue;
            }
            if (entry.scan == null && (entry.built == null || tick - entry.builtAt >= REFRESH_TICKS)) {
                entry.scan = new Scan(entry.station);
            }
            if (entry.scan != null) {
                budget -= advance(entry, budget, tick);
            }
        }
    }

    /** @return block reads since boot */
    public long probes() {
        return probes;
    }

    /** @return how many stations are held */
    public int held() {
        return entries.size();
    }

    /** @return the reads spent */
    private int advance(Entry entry, int budget, long tick) {
        Scan scan = entry.scan;
        TransportStations.Station station = entry.station;
        int spent = 0;
        while (spent < budget && scan.column < scan.columns.size()) {
            int[] column = scan.columns.get(scan.column);
            if (scan.y < scan.bottom) {
                scan.column++;
                scan.y = scan.top;
                scan.clearAbove = 0;
                continue;
            }
            BlockCell cell = new BlockCell(column[0], scan.y, column[1]);
            spent++;
            if (world.clear(station.dimension(), cell)) {
                scan.clearAbove++;
            } else {
                spent++;
                if (scan.clearAbove >= 2 && inside(station, cell) && world.floor(station.dimension(), cell)
                        && scan.candidates.size() < CANDIDATES) {
                    scan.candidates.add(cell);
                }
                scan.clearAbove = 0;
            }
            scan.y--;
        }
        probes += spent;
        if (scan.column >= scan.columns.size()) {
            entry.built = new Catalog(station.key(), ++entry.revision, pick(station, scan.candidates));
            entry.builtAt = tick;
            entry.scan = null;
        }
        return spent;
    }

    private static boolean inside(TransportStations.Station station, BlockCell cell) {
        double dx = cell.x() + 0.5 - station.centre().x();
        double dy = cell.y() + 1.0 - station.centre().y();
        double dz = cell.z() + 0.5 - station.centre().z();
        return dx * dx + dy * dy + dz * dz <= (double) station.radiusMetres() * station.radiusMetres();
    }

    /** The nearest the centre, each at least {@link #SEPARATION} from every one already kept. */
    static List<Site> pick(TransportStations.Station station, List<BlockCell> candidates) {
        List<BlockCell> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparingDouble((BlockCell cell) -> distanceSquared(station, cell))
                .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::x).thenComparingInt(BlockCell::z));
        List<Site> kept = new ArrayList<>();
        for (BlockCell cell : sorted) {
            if (kept.size() >= MAX_SITES) {
                break;
            }
            boolean apart = kept.stream().allMatch(site -> {
                double dx = site.floor().x() - cell.x();
                double dy = site.floor().y() - cell.y();
                double dz = site.floor().z() - cell.z();
                return dx * dx + dy * dy + dz * dz >= SEPARATION * SEPARATION;
            });
            if (apart) {
                kept.add(new Site(kept.size(), cell));
            }
        }
        return kept;
    }

    private static double distanceSquared(TransportStations.Station station, BlockCell cell) {
        double dx = cell.x() + 0.5 - station.centre().x();
        double dy = cell.y() + 1.0 - station.centre().y();
        double dz = cell.z() + 0.5 - station.centre().z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static final class Entry {
        TransportStations.Station station;
        long asked;
        Catalog built;
        long builtAt;
        int revision;
        Scan scan;

        Entry(TransportStations.Station station) {
            this.station = station;
        }
    }

    /** A scan in progress: columns on the grid within the sphere, each read from the top down. */
    private static final class Scan {
        final List<int[]> columns = new ArrayList<>();
        final int top;
        final int bottom;
        final List<BlockCell> candidates = new ArrayList<>();
        int column;
        int y;
        int clearAbove;

        Scan(TransportStations.Station station) {
            long r = station.radiusMetres();
            int cx = (int) Math.floor(station.centre().x());
            int cz = (int) Math.floor(station.centre().z());
            int minX = Math.floorDiv((int) (cx - r), GRID) * GRID;
            int minZ = Math.floorDiv((int) (cz - r), GRID) * GRID;
            for (int x = minX; x <= cx + r; x += GRID) {
                for (int z = minZ; z <= cz + r; z += GRID) {
                    double dx = x + 0.5 - station.centre().x();
                    double dz = z + 0.5 - station.centre().z();
                    if (dx * dx + dz * dz <= (double) r * r) {
                        columns.add(new int[] {x, z});
                    }
                }
            }
            top = (int) Math.ceil(station.centre().y() + r) + 2;
            bottom = (int) Math.floor(station.centre().y() - r) - 1;
            y = top;
        }
    }
}
