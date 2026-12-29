package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Where a transport may land on a ship besides her pads (ADR-0152 Amendment 7, plan section 7.3). For each room of her
 * published compartment topology it walks the room's air outward from its anchor cell, a bounded number of probes a
 * tick for every ship together, and keeps at most {@value #PER_COMPARTMENT} slots: solid floor below, two empty cells
 * for a body, no seat, console, door or lift beside or under it, at least {@value #SPACING} cells apart, those nearest
 * the room's floor centre first, and those clear of a wall before those against one. Every pad of every installation is
 * a site as well. A room its generator named takes that name ({@link ShipRoomNames}); else a room with a pad in it is
 * the TRANSPORTER ROOM, and any other DECK n, COMPARTMENT k.
 *
 * <p>A catalog is built only for ships a console asks about ({@link #request}) and rebuilt only when that ship's
 * topology publishes a new version, or the same version again with its rooms numbered differently (Issue #473). Its
 * order, its labels and its ids are a function of the topology and the blocks alone. Server thread only.
 */
public final class TransportSiteCatalog {

    /** Cell probes a tick, for every ship together. */
    public static final int PROBES_PER_TICK = 4_096;
    /** The most sites a room keeps. */
    public static final int PER_COMPARTMENT = 8;
    /** The least distance between two sites of a room, cells, along x or z. */
    public static final int SPACING = 2;
    /** The most cells of one room walked. */
    public static final int WALK_LIMIT = 4_096;
    /** The most sites a ship keeps. */
    public static final int MAX_SITES = 255;
    /** The label of a room holding a transporter pad. */
    public static final String TRANSPORTER_ROOM = "TRANSPORTER ROOM";

    private static final int[][] NEIGHBOURS = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};
    private static final int[][] BESIDE = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final Set<String> EXCLUDED_WORDS = Set.of("console", "station", "seat", "chair", "door",
            "turbolift", "airlock", "hangar", "ladder", "breach", "pad");

    /**
     * One place a transport may land.
     *
     * @param id its id, as a console names it back: this catalog's revision and its index
     * @param floor the cell the passenger stands on top of
     * @param room its room's label, an index into {@link Catalog#rooms()}
     * @param pad whether it is a transporter pad
     * @param vacuum whether its room is open to vacuum
     */
    public record Site(int id, BlockCell floor, int room, boolean pad, boolean vacuum) {

        public Site {
            Objects.requireNonNull(floor, "floor");
        }
    }

    /**
     * One ship's sites.
     *
     * @param ship the ship
     * @param topologyVersion the topology it was built from
     * @param revision its revision, bumped each build
     * @param rooms the room labels
     * @param sites the sites, pads first, in a fixed order
     * @param boxes each walked room's bounding box, by compartment (ADR-0155 D3's scan-depth rule reads it)
     */
    public record Catalog(ShipKey ship, long topologyVersion, int revision, List<String> rooms, List<Site> sites,
            Map<CompartmentId, BlockRegion> boxes) {

        public Catalog {
            Objects.requireNonNull(ship, "ship");
            rooms = List.copyOf(rooms);
            sites = List.copyOf(sites);
            boxes = Map.copyOf(boxes);
        }

        /**
         * @param id a site's id
         * @return the site it names in this catalog, empty when it names one of an older build
         */
        public Optional<Site> site(int id) {
            int index = id & 0xFF;
            if (id >>> 8 != (revision & 0x7FFFFF) || index >= sites.size()) {
                return Optional.empty();
            }
            return Optional.of(sites.get(index));
        }
    }

    private final Function<ShipKey, Optional<CompartmentPublishedView>> topology;
    private final ShipBlockPort blocks;
    private final ShipDirectory directory;
    private final Function<ShipKey, List<BlockCell>> pads;
    private final Map<ShipKey, Catalog> built = new HashMap<>();
    private final Map<ShipKey, Job> jobs = new LinkedHashMap<>();
    private final Set<ShipKey> wanted = new LinkedHashSet<>();
    private final Map<ShipKey, Integer> revisions = new HashMap<>();
    /** The names revision each built catalog used, so a newly named room rebuilds it. */
    private final Map<ShipKey, Long> namedAt = new HashMap<>();
    /** The lookup each built catalog was walked with: a version published again has another (Issue #473). */
    private final Map<ShipKey, CompartmentLookup> walkedWith = new HashMap<>();
    private ShipRoomNames names = new ShipRoomNames();
    private long probes;

    /**
     * Gives rooms their generator's names (plan section 7.3, step 4).
     *
     * @param rooms the named rooms
     */
    public void useNames(ShipRoomNames rooms) {
        this.names = Objects.requireNonNull(rooms, "rooms");
    }

    /**
     * @param topology each ship's published compartment topology
     * @param blocks her blocks
     * @param directory the live ships
     * @param pads the cells of every transporter pad she carries
     */
    public TransportSiteCatalog(Function<ShipKey, Optional<CompartmentPublishedView>> topology, ShipBlockPort blocks,
            ShipDirectory directory, Function<ShipKey, List<BlockCell>> pads) {
        this.topology = Objects.requireNonNull(topology, "topology");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.pads = Objects.requireNonNull(pads, "pads");
    }

    /**
     * Asks for a ship's catalog: it is built over the next ticks, and kept up to date while asked for.
     *
     * @param ship the ship
     * @return her catalog as last built, empty before the first
     */
    public Optional<Catalog> request(ShipKey ship) {
        wanted.add(ship);
        return Optional.ofNullable(built.get(ship));
    }

    /**
     * @param ship a ship
     * @return her catalog as last built
     */
    public Optional<Catalog> catalogOf(ShipKey ship) {
        return Optional.ofNullable(built.get(ship));
    }

    /**
     * Starts the builds that a newly published topology calls for and spends this tick's probes on them.
     *
     * @param tick the server tick
     */
    public void tick(long tick) {
        for (ShipKey ship : wanted) {
            if (jobs.containsKey(ship)) {
                continue;
            }
            Optional<CompartmentPublishedView> view = topology.apply(ship);
            Catalog current = built.get(ship);
            boolean renamed = current != null && namedAt.getOrDefault(ship, -1L) != names.revision();
            if (view.isPresent() && !view.get().dirty() && (current == null
                    || current.topologyVersion() != view.get().topologyVersion()
                    || walkedWith.get(ship) != view.get().lookup() || renamed)) {
                ShipResult<ShipHandle> handle = directory.resolve(ship);
                if (handle.isAvailable()) {
                    jobs.put(ship, new Job(handle.orElseThrow(), view.get()));
                }
            }
        }
        wanted.clear();
        int budget = PROBES_PER_TICK;
        var each = jobs.entrySet().iterator();
        while (each.hasNext() && budget > 0) {
            Map.Entry<ShipKey, Job> next = each.next();
            budget = next.getValue().advance(budget);
            if (next.getValue().done()) {
                int revision = revisions.merge(next.getKey(), 1, Integer::sum);
                namedAt.put(next.getKey(), names.revision());
                walkedWith.put(next.getKey(), next.getValue().view.lookup());
                built.put(next.getKey(), next.getValue().finish(revision));
                each.remove();
            }
        }
        probes += PROBES_PER_TICK - Math.max(0, budget);
    }

    /** @param ship a ship gone: her catalog and any build of it are dropped */
    public void forget(ShipKey ship) {
        built.remove(ship);
        jobs.remove(ship);
        wanted.remove(ship);
        revisions.remove(ship);
        namedAt.remove(ship);
        walkedWith.remove(ship);
    }

    /** @return every probe spent since boot, for diagnostics */
    public long probes() {
        return probes;
    }

    /** One ship's build, a few rooms a tick. */
    private final class Job {
        private final ShipHandle ship;
        private final CompartmentPublishedView view;
        private final List<Map.Entry<CompartmentId, CompartmentAggregates>> rooms;
        private final Set<BlockCell> padCells;
        private final Map<CompartmentId, List<Candidate>> chosen = new LinkedHashMap<>();
        private int room;
        private ArrayDeque<BlockCell> frontier;
        private Set<BlockCell> visited;
        private List<Candidate> candidates;
        private final Map<CompartmentId, BlockRegion> boxes = new HashMap<>();
        private int minX;
        private int minY;
        private int minZ;
        private int maxX;
        private int maxY;
        private int maxZ;

        private Job(ShipHandle ship, CompartmentPublishedView view) {
            this.ship = ship;
            this.view = view;
            this.rooms = new ArrayList<>(view.compartments().entrySet());
            this.rooms.sort(Comparator.comparing((Map.Entry<CompartmentId, CompartmentAggregates> entry) ->
                    entry.getValue().anchorCell(), TransportSiteCatalog::compareCells));
            this.padCells = new HashSet<>(pads.apply(ship.ship()));
        }

        private boolean done() {
            return room >= rooms.size() && frontier == null;
        }

        private int advance(int budget) {
            while (budget > 0 && !done()) {
                if (frontier == null) {
                    BlockCell anchor = rooms.get(room).getValue().anchorCell();
                    frontier = new ArrayDeque<>();
                    visited = new HashSet<>();
                    candidates = new ArrayList<>();
                    frontier.add(anchor);
                    visited.add(anchor);
                    minX = maxX = anchor.x();
                    minY = maxY = anchor.y();
                    minZ = maxZ = anchor.z();
                }
                CompartmentId id = rooms.get(room).getKey();
                while (budget > 0 && !frontier.isEmpty()) {
                    BlockCell cell = frontier.poll();
                    budget--;
                    minX = Math.min(minX, cell.x());
                    minY = Math.min(minY, cell.y());
                    minZ = Math.min(minZ, cell.z());
                    maxX = Math.max(maxX, cell.x());
                    maxY = Math.max(maxY, cell.y());
                    maxZ = Math.max(maxZ, cell.z());
                    for (int[] step : NEIGHBOURS) {
                        BlockCell next = new BlockCell(cell.x() + step[0], cell.y() + step[1], cell.z() + step[2]);
                        if (visited.size() < WALK_LIMIT && !visited.contains(next)
                                && view.lookup().compartmentAt(next).filter(id::equals).isPresent()) {
                            visited.add(next);
                            frontier.add(next);
                        }
                    }
                    budget -= probe(id, cell);
                }
                if (frontier.isEmpty()) {
                    boxes.put(id, BlockRegion.between(new BlockCell(minX, minY, minZ),
                            new BlockCell(maxX, maxY, maxZ)));
                    chosen.put(id, choose(candidates));
                    frontier = null;
                    visited = null;
                    candidates = null;
                    room++;
                }
            }
            return budget;
        }

        /** Tests one air cell as a body's feet; returns the probes spent. */
        private int probe(CompartmentId id, BlockCell feet) {
            BlockCell below = new BlockCell(feet.x(), feet.y() - 1, feet.z());
            BlockCell head = new BlockCell(feet.x(), feet.y() + 1, feet.z());
            if (padCells.contains(below) || view.lookup().compartmentAt(head).filter(id::equals).isEmpty()) {
                return 0;
            }
            Optional<BlockSample> floor = sample(below);
            if (floor.isEmpty() || !floor.get().solid() || excluded(floor.get().type())) {
                return 1;
            }
            int spent = 1;
            int walls = 0;
            for (int[] side : BESIDE) {
                Optional<BlockSample> beside = sample(new BlockCell(feet.x() + side[0], feet.y(), feet.z() + side[2]));
                spent++;
                if (beside.isEmpty()) {
                    return spent;
                }
                BlockTypeId type = beside.get().type();
                if (!type.equals(BlockTypeId.AIR) && excluded(type)) {
                    return spent;
                }
                if (beside.get().solid()) {
                    walls++;
                }
            }
            candidates.add(new Candidate(below, walls > 0));
            return spent;
        }

        private Optional<BlockSample> sample(BlockCell cell) {
            ShipResult<BlockSample> sample = blocks.sample(ship, cell);
            return sample.isAvailable() ? Optional.of(sample.orElseThrow()) : Optional.empty();
        }

        private Catalog finish(int revision) {
            List<String> labels = new ArrayList<>();
            Map<CompartmentId, Integer> labelOf = new HashMap<>();
            Set<CompartmentId> withPads = new HashSet<>();
            for (BlockCell pad : padCells) {
                view.lookup().compartmentAt(new BlockCell(pad.x(), pad.y() + 1, pad.z())).ifPresent(withPads::add);
            }
            TreeSet<Integer> decks = new TreeSet<>();
            for (List<Candidate> list : chosen.values()) {
                list.stream().mapToInt(c -> c.floor().y()).min().ifPresent(decks::add);
            }
            List<Integer> deckList = new ArrayList<>(decks);
            Map<Integer, Integer> perDeck = new HashMap<>();
            // The generator's names: a compartment holding a named cell takes that name (step 4).
            Map<CompartmentId, String> named = new HashMap<>();
            for (Map.Entry<BlockCell, String> name : names.namesOf(ship.ship()).entrySet()) {
                view.lookup().compartmentAt(name.getKey()).ifPresent(id -> named.putIfAbsent(id, name.getValue()));
            }
            for (Map.Entry<CompartmentId, List<Candidate>> entry : chosen.entrySet()) {
                String label;
                if (named.containsKey(entry.getKey())) {
                    label = named.get(entry.getKey());
                } else if (withPads.contains(entry.getKey())) {
                    label = TRANSPORTER_ROOM;
                } else if (entry.getValue().isEmpty()) {
                    continue;
                } else {
                    int lowest = entry.getValue().stream().mapToInt(c -> c.floor().y()).min().orElseThrow();
                    int deck = deckList.indexOf(lowest) + 1;
                    int k = perDeck.merge(deck, 1, Integer::sum);
                    label = "DECK " + deck + " — COMPARTMENT " + k;
                }
                int index = labels.indexOf(label);
                if (index < 0) {
                    labels.add(label);
                    index = labels.size() - 1;
                }
                labelOf.put(entry.getKey(), index);
            }
            List<Site> sites = new ArrayList<>();
            int stamp = (revision & 0x7FFFFF) << 8;
            List<BlockCell> sortedPads = new ArrayList<>(padCells);
            sortedPads.sort(TransportSiteCatalog::compareCells);
            for (BlockCell pad : sortedPads) {
                if (sites.size() >= MAX_SITES) {
                    break;
                }
                Optional<CompartmentId> in = view.lookup().compartmentAt(new BlockCell(pad.x(), pad.y() + 1,
                        pad.z()));
                sites.add(new Site(stamp | sites.size(), pad, in.map(labelOf::get).orElse(-1), true,
                        in.map(c -> view.compartments().get(c).breached()).orElse(false)));
            }
            for (Map.Entry<CompartmentId, List<Candidate>> entry : chosen.entrySet()) {
                boolean breached = view.compartments().get(entry.getKey()).breached();
                for (Candidate candidate : entry.getValue()) {
                    if (sites.size() >= MAX_SITES) {
                        break;
                    }
                    sites.add(new Site(stamp | sites.size(), candidate.floor(),
                            labelOf.getOrDefault(entry.getKey(), -1), false, breached));
                }
            }
            return new Catalog(ship.ship(), view.topologyVersion(), revision, labels, sites, boxes);
        }
    }

    private record Candidate(BlockCell floor, boolean againstWall) {
    }

    /** Those clear of a wall first, then nearest the room's floor centre, spaced apart; deterministic. */
    static List<Candidate> choose(List<Candidate> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        double cx = candidates.stream().mapToInt(c -> c.floor().x()).average().orElse(0);
        double cz = candidates.stream().mapToInt(c -> c.floor().z()).average().orElse(0);
        int lowest = candidates.stream().mapToInt(c -> c.floor().y()).min().orElseThrow();
        List<Candidate> ordered = new ArrayList<>(candidates);
        ordered.sort(Comparator.comparing(Candidate::againstWall)
                .thenComparingInt(c -> c.floor().y() - lowest)
                .thenComparingDouble(c -> {
                    double dx = c.floor().x() - cx;
                    double dz = c.floor().z() - cz;
                    return dx * dx + dz * dz;
                })
                .thenComparing(Candidate::floor, TransportSiteCatalog::compareCells));
        List<Candidate> kept = new ArrayList<>();
        for (Candidate candidate : ordered) {
            if (kept.size() >= PER_COMPARTMENT) {
                break;
            }
            boolean spaced = true;
            for (Candidate other : kept) {
                if (other.floor().y() == candidate.floor().y()
                        && Math.abs(other.floor().x() - candidate.floor().x()) < SPACING
                        && Math.abs(other.floor().z() - candidate.floor().z()) < SPACING) {
                    spaced = false;
                    break;
                }
            }
            if (spaced) {
                kept.add(candidate);
            }
        }
        return kept;
    }

    private static boolean excluded(BlockTypeId type) {
        String path = type.path();
        for (String word : EXCLUDED_WORDS) {
            if (path.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static int compareCells(BlockCell a, BlockCell b) {
        int y = Integer.compare(a.y(), b.y());
        if (y != 0) {
            return y;
        }
        int x = Integer.compare(a.x(), b.x());
        return x != 0 ? x : Integer.compare(a.z(), b.z());
    }
}
