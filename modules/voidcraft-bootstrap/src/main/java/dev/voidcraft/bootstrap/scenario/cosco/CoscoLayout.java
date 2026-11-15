package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The USS Cosco's deck plan: decks, rooms, corridors, stairwells, lift lobbies, pressure zones,
 * airlocks, and every cell reserved for the systems pass (M5b).
 *
 * <p>Built once from a {@link CoscoShape}, it holds a few numbers per feature — never a block list — so
 * {@link CoscoHull} can paint any 16-cube of the ship on demand. It is also the ship's documentation in
 * code: {@link #decks()} is the deck table, {@link #rooms()} every room with a cell a player can stand
 * in, {@link #zones()} the pressure zones, and {@link #reservations()} where each console, reactor
 * core, life-support unit, weapon mount, sensor, engine, lift-engine site, turbolift pad, gravity
 * generator and computer core goes.
 */
public final class CoscoLayout {

    /**
     * A deck: numbered from the top, deck 1 being the main bridge's.
     *
     * @param number its number
     * @param floor its floor's height
     * @param parts the hull regions it runs through
     */
    public record Deck(int number, int floor, List<CoscoShape.Region> parts) {
    }

    /**
     * A room: somewhere a player can walk to.
     *
     * @param id a stable identifier
     * @param kind what it is for
     * @param name its name on the deck table
     * @param deck the deck its floor is on (the lowest, for a room several decks tall)
     * @param zone its pressure zone
     * @param anchor a cell a player stands in, inside it: feet here, head above
     * @param region the hull region it is in
     */
    public record Room(String id, CoscoRooms.Kind kind, String name, int deck, int zone, BlockCell anchor,
            CoscoShape.Region region) {
    }

    /**
     * A pressure zone.
     *
     * @param id its number
     * @param name its name
     * @param seed an interior air cell inside it
     * @param lifeSupport the cells reserved for its life-support units: at least two
     */
    public record Zone(int id, String name, BlockCell seed, List<BlockCell> lifeSupport) {
    }

    /** What a reserved cell is for. */
    public enum ReservationKind {
        CONSOLE, VIEWSCREEN, HULL_CAMERA, WARP_CORE, REACTOR_CORE, SHIELD_GENERATOR, SHIELD_EMITTER, LIFE_SUPPORT,
        GRAVITY_GENERATOR, TORPEDO_LAUNCHER, TORPEDO_MAGAZINE, PHASER, POINT_DEFENSE, SENSOR, MAIN_ENGINE,
        RETRO_ENGINE, LATERAL_ENGINE, DORSAL_ENGINE, RCS, LIFT_ENGINE, TURBOLIFT_PAD, BEAM, SPINAL,
        TRACTOR_EMITTER,
        /** The ship computer's cores (ADR-0136 D2): two in the saucer's Computer Core room, one on each bus. */
        COMPUTER_CORE
    }

    /**
     * A cell reserved for a system block the systems pass places.
     *
     * @param kind what goes there
     * @param label its name: a console's role, a pad's stop, a mount's station
     * @param cell the cell: air inside the hull, or a skin cell for an exterior mount
     * @param facing which way the block must face, when it has a front
     * @param zone the pressure zone it serves, or 0 for the exterior
     * @param access where a player stands to use it, when a player must
     * @param group what it belongs to: a bridge, a lift bank, a plant, a bus
     */
    public record Reservation(ReservationKind kind, String label, BlockCell cell, Optional<BlockFacing> facing,
            int zone, Optional<BlockCell> access, String group) {
    }

    /**
     * A strip of floor grating down a corridor's centre. The power grid itself is grown through her
     * structure by the systems pass ({@link CoscoSystems}), not drawn along these.
     *
     * @param deck the deck
     * @param route which corridor
     * @param from one end, or a point on a ring channel
     * @param to the other end, or the same point for a ring
     */
    public record ConduitChannel(int deck, String route, BlockCell from, BlockCell to) {
    }

    /**
     * A bank of turbolift lobbies stacked deck over deck.
     *
     * @param name its name
     * @param pads its pads, top deck first
     */
    public record LiftBank(String name, List<Reservation> pads) {
    }

    private final CoscoShape shape;
    private final HullProfile profile;
    final SaucerPlan saucer;
    final SecondaryPlan secondary;
    final NeckPlan neck;
    final NacellePlan portNacelle;
    final NacellePlan starboardNacelle;
    final CoscoZones zones;
    final int czi;
    final List<CoscoFeature> features = new ArrayList<>();
    final List<Stairwell> stairwells = new ArrayList<>();
    final List<PylonCrawlway> crawlways = new ArrayList<>();
    final List<AirlockModule> airlocks = new ArrayList<>();
    final List<BoxRoom> boxRooms = new ArrayList<>();
    final List<BlockRegion> keepOut = new ArrayList<>();
    final List<BlockRegion> belts = new ArrayList<>();
    final List<BlockRegion> bigWindows = new ArrayList<>();
    final List<BlockRegion> hullDoors = new ArrayList<>();
    final List<HullLettering.Decal> decals = new ArrayList<>();
    final List<Room> rooms = new ArrayList<>();
    final ReservationLedger ledger = new ReservationLedger();
    final List<ConduitChannel> channels = new ArrayList<>();
    final List<LiftBank> liftBanks = new ArrayList<>();
    final List<Zone> zoneList = new ArrayList<>();
    final List<Deck> deckList = new ArrayList<>();
    /** Features a hull too small for them went without: empty at the design length. */
    final List<String> notes = new ArrayList<>();
    final Stairwell tower;
    final BlockRegion towerColumn;
    final LayoutFit fit;

    /**
     * The plan for a hull.
     *
     * @param shape the silhouette
     */
    public CoscoLayout(CoscoShape shape) {
        this(shape, HullProfile.COSCO);
    }

    /**
     * The plan for a hull wearing a profile's name.
     *
     * @param shape the silhouette
     * @param profile whose name and registry the hull carries
     */
    public CoscoLayout(CoscoShape shape, HullProfile profile) {
        this.shape = shape;
        this.profile = profile;
        if (!shape.tuning().equals(profile.tuning())) {
            throw new IllegalArgumentException("a shape drawn with " + shape.tuning() + " cannot wear " + profile
                    + ", whose plan is drawn with " + profile.tuning());
        }
        if (profile.tuning().compactPlan() && shape.length() < ScaleTuning.COMPACT_MIN_LENGTH) {
            throw new IllegalArgumentException("a compact plan needs a hull at least " + ScaleTuning.COMPACT_MIN_LENGTH
                    + " long, not " + shape.length());
        }
        if (shape.length() < CoscoSpec.MIN_LENGTH) {
            throw new IllegalArgumentException("the Cosco's plan needs a hull at least " + CoscoSpec.MIN_LENGTH
                    + " long, not " + shape.length());
        }
        this.czi = (int) Math.floor(shape.saucer().cz());
        this.saucer = new SaucerPlan(shape);
        this.secondary = new SecondaryPlan(shape);
        this.neck = new NeckPlan(shape);
        this.portNacelle = new NacellePlan(shape.portNacelle(), shape.portPylon(), false);
        this.starboardNacelle = new NacellePlan(shape.starboardNacelle(), shape.starboardPylon(), true);
        this.tower = planTower();
        this.towerColumn = BlockRegion.between(new BlockCell(tower.lane() - 1, tower.lowFloor(), tower.z0() - 2),
                new BlockCell(tower.lane() + 2, tower.highFloor() + CoscoSpec.DECK_PITCH, tower.z0() + 7));
        List<BlockRegion> neckOwned = new ArrayList<>();
        neckOwned.add(towerColumn);
        neckOwned.addAll(towerAnnexes());
        this.zones = new CoscoZones(shape, saucer, secondary, portNacelle, starboardNacelle, neckOwned,
                neckLowFloor(), neckHighFloor());
        this.fit = new LayoutFit(this);
        stairwells.add(tower);
        keepOut.add(towerColumn);
        planCoreStairwells();
        planCrawlway(shape.portPylon(), portNacelle, "Port pylon crawlway");
        planCrawlway(shape.starboardPylon(), starboardNacelle, "Starboard pylon crawlway");
        planSecondaryStairwells();
        planKeelStair();
        if (shape.tuning().compactPlan()) {
            planFrameDecks();
        }
        planNacelleStairwells();
        planBridgeDeck();
        planSecondaryRooms();
        planSaucerRooms();
        planAirlocks();
        trimStairwells();
        fit.registerRooms();
        fit.furnish();
        fit.planZones();
        fit.planLiftBanks();
        fit.planExterior();
        fit.planChannels();
        planDecks();
        features.addAll(stairwells);
        features.addAll(crawlways);
        features.addAll(airlocks);
        features.sort(Comparator.comparing(CoscoFeature::phase));
    }

    // ------------------------------------------------------------------ public reads

    /** @return whose name and registry the hull carries */
    public HullProfile profile() {
        return profile;
    }

    /** @return the silhouette */
    public CoscoShape shape() {
        return shape;
    }

    /** @return every deck, deck 1 first */
    public List<Deck> decks() {
        return Collections.unmodifiableList(deckList);
    }

    /**
     * A deck's number from its floor's height.
     *
     * @param floor a floor height on the deck grid
     * @return its number: 1 for the main bridge's floor
     */
    public int deckNumber(int floor) {
        return (shape.bridgeFloor() - floor) / CoscoSpec.DECK_PITCH + 1;
    }

    /**
     * A deck's floor height from its number.
     *
     * @param deck a deck number
     * @return its floor's height
     */
    public int floorOfDeck(int deck) {
        return shape.bridgeFloor() - (deck - 1) * CoscoSpec.DECK_PITCH;
    }

    /** @return every room a player can reach */
    public List<Room> rooms() {
        return Collections.unmodifiableList(rooms);
    }

    /** @return every pressure zone */
    public List<Zone> zones() {
        return Collections.unmodifiableList(zoneList);
    }

    /** @return every reserved cell */
    public List<Reservation> reservations() {
        return ledger.all();
    }

    /**
     * The reservations of one kind.
     *
     * @param kind the kind
     * @return those reservations
     */
    public List<Reservation> reservations(ReservationKind kind) {
        return ledger.all().stream().filter(r -> r.kind() == kind).toList();
    }

    /** @return the airlocks */
    public List<AirlockModule> airlocks() {
        return Collections.unmodifiableList(airlocks);
    }

    /**
     * The great doors set into her skin — the shuttle bay's and the hangars' — each as the box its
     * leaves fill. They open onto space, and nothing feeds their motors ({@link CoscoSystems}).
     *
     * @return the doors
     */
    public List<BlockRegion> hullDoors() {
        return Collections.unmodifiableList(hullDoors);
    }

    /** @return the stairwells, the neck's tower first */
    public List<StairwellView> stairwells() {
        return stairwells.stream().map(s -> new StairwellView(s.name(), s.lowFloor(), s.highFloor(),
                s.landings())).toList();
    }

    /**
     * A stairwell as the plan reports it.
     *
     * @param name its name
     * @param lowFloor its lowest deck's floor
     * @param highFloor its highest deck's floor
     * @param landings a standing cell at each deck, lowest first
     */
    public record StairwellView(String name, int lowFloor, int highFloor, List<BlockCell> landings) {
    }

    /** @return the turbolift banks and their pads */
    public List<LiftBank> liftBanks() {
        return Collections.unmodifiableList(liftBanks);
    }

    /** @return the conduit routing channels */
    public List<ConduitChannel> conduitChannels() {
        return Collections.unmodifiableList(channels);
    }

    /** @return every line of hull lettering */
    public List<HullLettering.Decal> decals() {
        return Collections.unmodifiableList(decals);
    }

    /**
     * The pressure zone of an interior cell.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return its zone, 0 outside the hull
     */
    public int zoneOf(int x, int y, int z) {
        return zones.zoneOf(x, y, z);
    }

    /**
     * The pressure zone a system block or a conduit belongs to, for the power grid's zones (Issue #279):
     * its own zone, or for a mount set into her skin the nearest zone within six cells of it — the zone
     * whose loss takes the block with it.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return the zone, 0 when no zone is that near
     */
    public int systemZoneOf(int x, int y, int z) {
        int own = zoneOf(x, y, z);
        if (own != 0) {
            return own;
        }
        for (int distance = 1; distance <= 6; distance++) {
            for (int dx = -distance; dx <= distance; dx++) {
                int ry = distance - Math.abs(dx);
                for (int dy = -ry; dy <= ry; dy++) {
                    int rz = ry - Math.abs(dy);
                    for (int dz : rz == 0 ? new int[] {0} : new int[] {-rz, rz}) {
                        int zone = zoneOf(x + dx, y + dy, z + dz);
                        if (zone != 0) {
                            return zone;
                        }
                    }
                }
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------ probes

    /** Whether a cell is inside the hull. */
    boolean inside(int x, int y, int z) {
        return shape.inside(x, y, z);
    }

    /**
     * Whether a cell is interior (inside, and deeper than the shell), as the generator will find it.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return true when interior
     */
    boolean interiorAt(int x, int y, int z) {
        int layers = belted(x, y, z) ? 3 : 2;
        for (int dx = -layers; dx <= layers; dx++) {
            int rx = layers - Math.abs(dx);
            for (int dy = -rx; dy <= rx; dy++) {
                int rz = rx - Math.abs(dy);
                for (int dz = -rz; dz <= rz; dz++) {
                    if (!shape.inside(x + dx, y + dy, z + dz)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Whether a cell is walkable space: interior at feet and head height, over a floor.
     *
     * @param x cell x
     * @param feet the feet cell's height
     * @param z cell z
     * @return true when a player could stand there, walls aside
     */
    boolean standable(int x, int feet, int z) {
        return interiorAt(x, feet, z) && interiorAt(x, feet + 1, z) && shape.inside(x, feet - 1, z);
    }

    /** Whether a cell lies under an armour belt: the shell there is three layers. */
    boolean belted(int x, int y, int z) {
        if (shape.bridgeModule().contains(x, y, z) || shape.bridgeDome().contains(x, y, z)) {
            return y >= shape.bridgeFloor() - 3;
        }
        for (BlockRegion belt : belts) {
            if (contains(belt, x, y, z)) {
                return true;
            }
        }
        return false;
    }

    static boolean contains(BlockRegion region, int x, int y, int z) {
        return x >= region.min().x() && x <= region.max().x() && y >= region.min().y() && y <= region.max().y()
                && z >= region.min().z() && z <= region.max().z();
    }

    boolean keptOut(int x, int y, int z) {
        for (BlockRegion region : keepOut) {
            if (contains(region, x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a cell is corridor-like: part of a route a bulkhead crossing it must leave open with a
     * door. Rooms are not; when a zone boundary runs through one it becomes a wall.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return true on a route
     */
    boolean passage(int x, int y, int z) {
        for (PylonCrawlway crawlway : crawlways) {
            if (crawlway.onRoute(x, y, z)) {
                return true;
            }
        }
        for (Stairwell well : stairwells) {
            if (well.opening(x, y, z)) {
                return true;
            }
        }
        if (contains(towerColumn, x, y, z)) {
            int level = CoscoSpec.levelOf(y);
            int zz = z - tower.z0();
            boolean landing = zz == -1 || zz == 0 || zz == 5 || zz == 6;
            return level >= 1 && level <= 3 && landing && (x == tower.lane() - 1 || x == tower.lane()
                    || x == tower.lane() + 1);
        }
        CoscoShape.Region region = shape.planRegionOf(x, y, z);
        if (region == null) {
            return false;
        }
        return switch (region) {
            case SAUCER -> {
                SaucerPlan.Where w = new SaucerPlan.Where();
                saucer.locate(x, y, z, w);
                yield w.kind == SaucerPlan.Kind.CORRIDOR || w.kind == SaucerPlan.Kind.AVENUE
                        || (w.kind == SaucerPlan.Kind.CORE && Math.abs(coreOffAvenue(x, z)) < SaucerPlan.AVENUE_HALF
                        && w.r >= saucer.coreRadius() - 3.0);
            }
            case SECONDARY -> {
                SecondaryPlan.Where w = new SecondaryPlan.Where();
                secondary.locate(x, y, z, w);
                yield w.kind == SecondaryPlan.Kind.SPINE || w.kind == SecondaryPlan.Kind.SIDE
                        || w.kind == SecondaryPlan.Kind.CROSS;
            }
            case NACELLE_PORT, NACELLE_STARBOARD -> {
                NacellePlan plan = region == CoscoShape.Region.NACELLE_PORT ? portNacelle : starboardNacelle;
                NacellePlan.Where w = new NacellePlan.Where();
                plan.locate(x, y, z, w);
                yield w.kind == NacellePlan.Kind.SPINE || w.kind == NacellePlan.Kind.CROSS;
            }
            case NECK -> neck.locate(x, y, z) == NeckPlan.Kind.CORRIDOR;
            default -> false;
        };
    }

    /**
     * Whether a floor cell lies on a conduit routing channel: the centre line of a corridor, which the
     * generator lays in grating for the systems pass to run power along. Nothing else may take it.
     *
     * @param x cell x
     * @param y the floor's height
     * @param z cell z
     * @return true on a channel
     */
    boolean channelAt(int x, int y, int z) {
        CoscoShape.Region region = shape.planRegionOf(x, y, z);
        if (region == null) {
            return false;
        }
        return switch (region) {
            case SAUCER -> {
                SaucerPlan.Where w = new SaucerPlan.Where();
                saucer.locate(x, y, z, w);
                yield w.kind == SaucerPlan.Kind.CORRIDOR ? Math.abs(w.r - saucer.bands().get(w.band).mid()) < 0.5
                        : w.kind == SaucerPlan.Kind.AVENUE && Math.abs(w.offAvenue) < 0.5;
            }
            case SECONDARY -> {
                SecondaryPlan.Where w = new SecondaryPlan.Where();
                secondary.locate(x, y, z, w);
                yield (w.kind == SecondaryPlan.Kind.SPINE && x == 0)
                        || (w.kind == SecondaryPlan.Kind.SIDE && SecondaryPlan.portX(x) == 14)
                        || (w.kind == SecondaryPlan.Kind.CROSS && z == secondary.crossCorridor(w.zone)[0] + 1);
            }
            case NACELLE_PORT, NACELLE_STARBOARD -> {
                NacellePlan plan = region == CoscoShape.Region.NACELLE_PORT ? portNacelle : starboardNacelle;
                NacellePlan.Where w = new NacellePlan.Where();
                plan.locate(x, y, z, w);
                yield w.kind == NacellePlan.Kind.SPINE && plan.localX(x) == plan.axis();
            }
            case NECK -> neck.locate(x, y, z) == NeckPlan.Kind.CORRIDOR && x == 0;
            default -> false;
        };
    }

    /**
     * Whether a cell is on a zone's bulkhead band: a face neighbour lies in a zone of lower id, so the
     * generator makes this cell bulkhead (or a door in one).
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return true on a band
     */
    boolean onZoneBand(int x, int y, int z) {
        int zone = zoneOf(x, y, z);
        if (zone == 0) {
            return false;
        }
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] s : steps) {
            int other = zoneOf(x + s[0], y + s[1], z + s[2]);
            if (other != 0 && other < zone) {
                return true;
            }
        }
        return false;
    }

    /** A core cell's signed distance from the nearest avenue's ray. */
    double coreOffAvenue(int x, int z) {
        double dx = x + 0.5 - shape.saucer().cx();
        double dz = z + 0.5 - shape.saucer().cz();
        double theta = Math.atan2(dx, dz);
        if (theta < 0) {
            theta += 2.0 * Math.PI;
        }
        int sector = (int) Math.round(theta / (2.0 * SaucerPlan.HALF_SECTOR)) % SaucerPlan.SECTORS;
        double phi = theta - SaucerPlan.avenueBearing(sector);
        if (phi > Math.PI) {
            phi -= 2.0 * Math.PI;
        }
        return Math.sqrt(dx * dx + dz * dz) * Math.sin(phi);
    }

    // ------------------------------------------------------------------ stairwells

    /** The deck range a stairwell can span at a place: every lane cell interior on each deck it serves. */
    int[] stairRange(int lane, int z0, int lowest, int highest) {
        // Every deck a flight climbs from needs four clear levels over its lanes; the deck it climbs to
        // last needs only three, because the last stair's climber needs head room, not a full deck.
        int best = -1;
        int bestLow = 0;
        int run = 0;
        int runLow = 0;
        for (int floor = lowest; floor <= highest; floor += CoscoSpec.DECK_PITCH) {
            if (lanesClear(lane, z0, floor, 3)) {
                if (run == 0) {
                    runLow = floor;
                }
                run++;
                if (run > best) {
                    best = run;
                    bestLow = runLow;
                }
            } else {
                run = 0;
            }
            if (!lanesClear(lane, z0, floor, 4)) {
                // A deck with only three clear levels can end a run but not carry it on.
                run = 0;
            }
        }
        if (best < 2) {
            return null;
        }
        return new int[] {bestLow, bestLow + (best - 1) * CoscoSpec.DECK_PITCH};
    }

    /**
     * Re-measures every stairwell once the armour belts are all laid: a belt thickens the shell, and a
     * landing planned before it may now lie in the liner. A stairwell whose end decks lost their room
     * gives them up; one left with fewer than two decks is dropped.
     */
    private void trimStairwells() {
        for (int i = 0; i < stairwells.size(); i++) {
            Stairwell well = stairwells.get(i);
            if (well == tower) {
                continue;
            }
            int low = well.lowFloor();
            int high = well.highFloor();
            while (low < high && !lanesClear(well.lane(), well.z0(), low, CoscoSpec.DECK_AIR)) {
                low += CoscoSpec.DECK_PITCH;
            }
            while (high > low && !lanesClear(well.lane(), well.z0(), high, 3)) {
                high -= CoscoSpec.DECK_PITCH;
            }
            if (low == well.lowFloor() && high == well.highFloor()) {
                continue;
            }
            if (high - low < CoscoSpec.DECK_PITCH) {
                notes.add(well.name() + " lost its decks to the armour belts");
                stairwells.remove(i--);
            } else {
                stairwells.set(i, new Stairwell(well.name(), well.lane(), well.z0(), low, high, well.doors()));
            }
        }
    }

    private boolean lanesClear(int lane, int z0, int floor, int levels) {
        for (int x = lane; x <= lane + 1; x++) {
            for (int z = z0 - 1; z <= z0 + 6; z++) {
                if (!inside(x, floor, z)) {
                    return false;
                }
                for (int level = 1; level <= levels; level++) {
                    if (!interiorAt(x, floor + level, z)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * The secondary hull rooms the neck's tower opens into on its far side, below the neck: they share the
     * tower's air and zone, since the tower is the only way in. On a deck with side corridors a room ends
     * at its side corridor's wall; on a narrower deck it runs to the hull.
     */
    private List<BlockRegion> towerAnnexes() {
        List<BlockRegion> boxes = new ArrayList<>();
        int top = Math.min(tower.highFloor(), neckLowFloor() - CoscoSpec.DECK_PITCH);
        for (int row : new int[] {tower.z0() - 1, tower.z0() + 6}) {
            int zone = secondary.zoneAt(row);
            int index = secondary.roomIndexAt(zone, row);
            if (index < 0) {
                continue;
            }
            int[] span = secondary.roomSpan(zone, index);
            for (int floor = tower.lowFloor(); floor <= top; floor += CoscoSpec.DECK_PITCH) {
                int outer = secondary.hasSideCorridors(floor, row) ? SecondaryPlan.SIDE_INNER - 1
                        : (int) Math.ceil(shape.bounds().max().x());
                BlockRegion box = BlockRegion.between(new BlockCell(tower.lane() + 2, floor, span[0]),
                        new BlockCell(outer, floor + CoscoSpec.DECK_AIR, span[1]));
                if (!boxes.contains(box)) {
                    boxes.add(box);
                }
            }
        }
        return boxes;
    }

    /** The neck zone's lowest floor: the first above every cell of the secondary hull's back under the neck. */
    private int neckLowFloor() {
        CoscoShape.Neck n = shape.neck();
        CoscoShape.Ellipsoid hull = shape.secondary();
        double top = 0.0;
        for (double z = n.bottomZ() - n.bottomChord() / 2.0; z <= n.bottomZ() + n.bottomChord() / 2.0; z += 1.0) {
            double pz = (z - hull.cz()) / hull.rz();
            if (pz >= -1.0 && pz <= 1.0) {
                top = Math.max(top, hull.centreYAt(pz) + hull.scaleAt(pz) * hull.ry());
            }
        }
        int floor = CoscoSpec.floorOf((int) Math.floor(top - 1.5));
        return floor < top - 1.5 ? floor + CoscoSpec.DECK_PITCH : floor;
    }

    /** The floor where the saucer's zones take over the neck: the saucer's first whole deck above it. */
    private int neckHighFloor() {
        double bottom = shape.saucer().bottomAt(0.46 * shape.saucer().radius()) + 2.0;
        int floor = CoscoSpec.floorOf((int) Math.floor(bottom));
        return floor < bottom ? floor + CoscoSpec.DECK_PITCH : floor;
    }

    private int lowestFloor() {
        return CoscoSpec.FLOOR_PHASE;
    }

    private Stairwell planTower() {
        CoscoShape.Neck n = shape.neck();
        // The tower stands where every height of the leaning neck overlaps: behind the top's centre.
        double overlapFore = Math.min(n.topZ() + n.topChord() / 2.0, n.bottomZ() + n.bottomChord() / 2.0) - 4.0;
        int z0 = (int) Math.floor(overlapFore) - 7 - (int) Math.round(0.02 * shape.length());
        // It climbs from the secondary hull's decks to the saucer's lowest, where the neck meets it; the
        // saucer's own stairwells take a walker on up. Rising further, its column (all the neck's zone)
        // would cut the saucer's sectors in two.
        int[] range = stairRange(3, z0, lowestFloor(), shape.keelDeckFloor());
        if (range == null) {
            throw new IllegalStateException("no deck range for the neck's stair tower at z0 " + z0);
        }
        return new Stairwell("Neck stair tower", 3, z0, range[0], range[1], Stairwell.Doors.BOTH_SIDES);
    }

    private void planCoreStairwells() {
        int z0 = czi - 11;
        for (int lane : new int[] {5, -7}) {
            int[] range = stairRange(lane, z0, shape.keelDeckFloor(), shape.bridgeFloor());
            if (range == null) {
                throw new IllegalStateException("no deck range for a core stairwell at lane " + lane);
            }
            Stairwell well = new Stairwell(lane > 0 ? "Core stairwell port" : "Core stairwell starboard", lane, z0,
                    range[0], range[1], Stairwell.Doors.ENDS);
            stairwells.add(well);
            keepOut.add(well.box());
        }
    }

    private void planSecondaryStairwells() {
        int engineeringZone = LayoutFit.engineeringZone(secondary);
        for (int zone = 1; zone < secondary.zoneCount(); zone++) {
            if (shape.tuning().compactPlan() && zone == engineeringZone) {
                // A short frame is all hall: main engineering fills it, so a stair here would stand inside it.
                // Its galleries carry every deck from the frames either side through to the other.
                notes.add("secondary hull frame " + (zone + 1) + " has no stairwell: main engineering fills the "
                        + "frame, and the stairs of the frames either side serve every deck");
                continue;
            }
            int[] rows = secondary.roomRows(zone);
            int z0 = zone == engineeringZone ? rows[1] - 7 : rows[0] + 2;
            if (z0 - 2 < rows[0] || z0 + 7 > rows[1] + 1) {
                z0 = rows[0] + 2;
            }
            // The first room of the frame, or the next that no crawlway stub or tower crosses.
            Stairwell well = null;
            for (int attempt = 0; attempt < secondary.roomsIn(zone) && well == null; attempt++) {
                int at = attempt == 0 ? z0 : secondary.roomSpan(zone, attempt)[0] + 2;
                // Up to the secondary hull's own top deck: the neck's tower goes on from there, and a
                // stairwell rising into the neck would cross the neck's zone.
                int[] range = stairRange(-5, at, lowestFloor(), neckLowFloor() - CoscoSpec.DECK_PITCH);
                if (range == null) {
                    continue;
                }
                Stairwell candidate = new Stairwell("Secondary hull stairwell, frame " + (zone + 1), -5, at,
                        range[0], range[1], Stairwell.Doors.BOTH_SIDES);
                boolean clear = true;
                for (BlockRegion region : keepOut) {
                    clear &= !overlaps(candidate.box(), region);
                }
                if (clear) {
                    well = candidate;
                }
            }
            if (well == null) {
                notes.add("secondary hull frame " + (zone + 1) + " has no room for a stairwell");
                continue;
            }
            stairwells.add(well);
            keepOut.add(well.box());
        }
    }

    /**
     * The decks each frame of a short secondary hull keeps in its own pressure zone: those its stairs climb to and,
     * for the frame main engineering fills, the hall's three. Every other deck of the frame belongs to the frame
     * after it ({@link CoscoZones#setFrameDecks}), so no zone is split in two bodies of air with no stair between.
     */
    private void planFrameDecks() {
        int frames = secondary.zoneCount();
        int[] low = new int[frames];
        int[] high = new int[frames];
        java.util.Arrays.fill(low, Integer.MAX_VALUE);
        java.util.Arrays.fill(high, Integer.MIN_VALUE);
        for (Stairwell well : stairwells) {
            if (well.name().startsWith("Secondary hull stairwell") || well.name().equals("Keel stair")) {
                int frame = secondary.zoneAt(well.z0() + 3);
                low[frame] = Math.min(low[frame], well.lowFloor());
                high[frame] = Math.max(high[frame], well.highFloor());
            }
        }
        int hall = LayoutFit.engineeringZone(secondary);
        int hallFloor = CoscoSpec.nearestFloor(shape.secondary().cy() - 2.5) - 2 * CoscoSpec.DECK_PITCH;
        low[hall] = hallFloor;
        high[hall] = hallFloor + 3 * CoscoSpec.DECK_PITCH;
        boolean[] serves = new boolean[frames];
        for (int frame = 0; frame < frames; frame++) {
            serves[frame] = low[frame] <= high[frame] && frame != hall && frame != 0;
        }
        for (int frame = 0; frame < frames; frame++) {
            if (low[frame] > high[frame] || frame == 0) {
                // The stern frame, or one with no stair: it keeps every deck it has.
                low[frame] = Integer.MIN_VALUE;
                high[frame] = Integer.MAX_VALUE;
            }
        }
        zones.setFrameDecks(low, high, serves);
    }

    /**
     * The keel stair: a stairwell in the spine at the secondary hull's fullest section, from the deck
     * above the keel down to the keel deck, whose rooms house the lift engines' plant.
     */
    private void planKeelStair() {
        int zone = secondary.zoneAt((int) Math.round(shape.secondary().cz() + 0.25 * shape.secondary().rz()));
        for (int index = secondary.roomsIn(zone) - 1; index >= 0; index--) {
            int z0 = secondary.roomSpan(zone, index)[0] + 2;
            int[] range = stairRange(-1, z0, lowestFloor(), lowestFloor() + 2 * CoscoSpec.DECK_PITCH);
            if (range == null || range[0] != lowestFloor()) {
                continue;
            }
            Stairwell well = new Stairwell("Keel stair", -1, z0, range[0], range[1],
                    Stairwell.Doors.ENDS_AND_AFT_SIDES);
            boolean clear = true;
            for (BlockRegion region : keepOut) {
                clear &= !overlaps(well.box(), region);
            }
            if (clear) {
                stairwells.add(well);
                keepOut.add(BlockRegion.between(well.box().min().offset(0, 0, -1), well.box().max().offset(0, 0, 1)));
                // The stair fills the spine beside this room: its rooms open onto the stair's aft landing.
                secondary.moveDoors(zone, index, range[0], range[1], z0 - 1);
                return;
            }
        }
        notes.add("no room for the keel stair");
    }

    private void planNacelleStairwells() {
        for (NacellePlan plan : List.of(portNacelle, starboardNacelle)) {
            int localLane = plan.axis() + 3;
            int lane = plan.mirrored() ? -1 - (localLane + 1) : localLane;
            int low = CoscoSpec.floorOf((int) Math.floor(plan.capsule().cy() - plan.capsule().radius()));
            int[] cross = plan.pylonCross();
            Stairwell well = null;
            // The first room of the amidships frame, as it always was. Where a shorter nacelle's stairwell
            // would stand across the cross corridor the pylon's crawlway arrives in (shutting the corridor off
            // from the airlock at its end), a hull that asks for it takes the next room that clears it.
            boolean search = shape.tuning().compactPlan();
            for (int zone : search ? new int[] {1, 0, 2} : new int[] {1}) {
                for (int index = 0; index < (search ? plan.roomsIn(zone) : 1) && well == null; index++) {
                    int z0 = plan.roomSpan(zone, index)[0] + 2;
                    if (search && z0 - 2 <= cross[1] && z0 + 7 >= cross[0]) {
                        continue;
                    }
                    int[] range = stairRange(lane, z0, low, low + 60);
                    if (range != null) {
                        well = new Stairwell((plan.mirrored() ? "Starboard" : "Port") + " nacelle stairwell", lane, z0,
                                range[0], range[1], Stairwell.Doors.BOTH_SIDES);
                    }
                }
            }
            if (well == null) {
                notes.add((plan.mirrored() ? "starboard" : "port") + " nacelle too slender for a stairwell");
                continue;
            }
            stairwells.add(well);
            keepOut.add(well.box());
        }
    }

    static boolean overlaps(BlockRegion a, BlockRegion b) {
        return CoscoShape.overlaps(a, b);
    }

    // ------------------------------------------------------------------ pylon crawlways

    private void planCrawlway(CoscoShape.Pylon pylon, NacellePlan nacelle, String name) {
        boolean mirrored = nacelle.mirrored();
        double rootX = Math.abs(pylon.rootX());
        double tipX = Math.abs(pylon.tipX());
        double slope = (pylon.tipY() - pylon.rootY()) / (tipX - rootX);
        int stubZ = (int) Math.round(pylon.rootZ()) - 1;
        // The stub leaves the spine on the highest secondary deck from which a straight run outboard
        // reaches clear of the secondary hull's side still inside the pylon, with the first flight
        // fully outside the secondary hull so no bulkhead crosses a stair.
        List<PylonCrawlway.Flight> flights = new ArrayList<>();
        List<PylonCrawlway.Walk> walks = new ArrayList<>();
        int stubFloor = -1;
        int firstX = -1;
        for (int floor = CoscoSpec.floorOf((int) Math.floor(pylon.rootY() + 6)); floor >= 7;
                floor -= CoscoSpec.DECK_PITCH) {
            double hw = secondary.halfWidth(floor + 1.5, stubZ + 1.0);
            int start = (int) Math.ceil(hw) + 2;
            boolean ok = start >= 4;
            for (int lx = 2; lx <= start && ok; lx++) {
                int x = mirrored ? -1 - lx : lx;
                for (int z = stubZ; z <= stubZ + 1 && ok; z++) {
                    ok = inside(x, floor, z) && interiorAt(x, floor + 1, z) && interiorAt(x, floor + 2, z);
                }
            }
            if (ok) {
                stubFloor = floor;
                firstX = start;
                break;
            }
        }
        if (stubFloor < 0) {
            notes.add(name + ": the pylon is too slender for a crawlway");
            return;
        }
        walks.add(new PylonCrawlway.Walk(stubFloor, 2, firstX, stubZ, stubZ));
        int floor = stubFloor;
        int x = firstX;
        int z = stubZ;
        CoscoShape.Capsule capsule = mirrored ? shape.starboardNacelle() : shape.portNacelle();
        int[] cross = nacelle.pylonCross();
        for (int guard = 0; guard < 60; guard++) {
            // Keep the flight centred in the pylon: where the slab's centreline passes the flight's middle.
            double midY = floor + 2.5;
            double centreX = rootX + (midY - pylon.rootY()) / slope;
            int wantX = (int) Math.round(centreX - 2.5 + 2.0);
            double t = pylon.along(mirrored ? -(centreX) : centreX, midY);
            int wantZ = (int) Math.round(pylon.centreZAt(Math.max(0.0, Math.min(1.0, t)))) - 1;
            boolean nacelleDeck = floor + CoscoSpec.DECK_PITCH >= capsule.cy() - capsule.radius() + 4;
            if (nacelleDeck) {
                wantZ = cross[0];
            }
            int startX = Math.max(x, wantX);
            if (startX != x || wantZ != z) {
                walks.add(new PylonCrawlway.Walk(floor, x, startX, Math.min(z, wantZ), Math.max(z, wantZ)));
            }
            flights.add(new PylonCrawlway.Flight(floor, startX, wantZ));
            floor += CoscoSpec.DECK_PITCH;
            x = startX + 5;
            z = wantZ;
            int hx = mirrored ? -1 - x : x;
            if (shape.regionOf(hx, floor + 1, z) == (mirrored ? CoscoShape.Region.NACELLE_STARBOARD
                    : CoscoShape.Region.NACELLE_PORT) && interiorAt(hx, floor + 1, z)) {
                int spine = nacelle.axis() - 2;
                walks.add(new PylonCrawlway.Walk(floor, x, spine, z, z));
                PylonCrawlway crawlway = new PylonCrawlway(name, mirrored, flights, walks);
                crawlways.add(crawlway);
                for (PylonCrawlway.Walk walk : walks) {
                    int a = mirrored ? -1 - walk.xFrom() : walk.xFrom();
                    int b = mirrored ? -1 - walk.xTo() : walk.xTo();
                    keepOut.add(BlockRegion.between(new BlockCell(Math.min(a, b), walk.floor(),
                            Math.min(walk.zFrom(), walk.zTo()) - 1), new BlockCell(Math.max(a, b),
                            walk.floor() + CoscoSpec.DECK_AIR, Math.max(walk.zFrom(), walk.zTo()) + 2)));
                }
                for (PylonCrawlway.Flight flight : flights) {
                    // A flight cuts the deck above it away: nothing may stand over it.
                    int a = mirrored ? -1 - flight.x() : flight.x();
                    int b = mirrored ? -1 - (flight.x() + 5) : flight.x() + 5;
                    keepOut.add(BlockRegion.between(new BlockCell(Math.min(a, b), flight.floor(), flight.z() - 1),
                            new BlockCell(Math.max(a, b), flight.floor() + CoscoSpec.DECK_PITCH + CoscoSpec.DECK_AIR,
                                    flight.z() + 2)));
                }
                openRoomsBeside(walks.get(0));
                return;
            }
        }
        notes.add(name + ": the crawlway never reached the nacelle");
    }

    /**
     * The crawlway's stub runs across a secondary hull room's middle, where its doorways were, and its
     * rails wall the room off: each part of the room left either side gets doorways of its own.
     */
    private void openRoomsBeside(PylonCrawlway.Walk stub) {
        int zone = secondary.zoneAt(stub.zFrom());
        int index = secondary.roomIndexAt(zone, stub.zFrom());
        if (index < 0) {
            return;
        }
        int[] span = secondary.roomSpan(zone, index);
        int aftRail = Math.min(stub.zFrom(), stub.zTo()) - 1;
        int foreRail = Math.max(stub.zFrom(), stub.zTo()) + 2;
        if (aftRail - 2 >= span[0]) {
            secondary.moveDoors(zone, index, stub.floor(), stub.floor(), aftRail - 2);
        }
        if (foreRail + 2 <= span[1]) {
            secondary.moveDoors(zone, index, stub.floor(), stub.floor(), foreRail + 1);
        }
    }

    // ------------------------------------------------------------------ deck 1

    private void planBridgeDeck() {
        BridgeDeck deck = new BridgeDeck(this);
        features.add(deck);
        fit.registerBridgeDeck(deck);
    }

    // ------------------------------------------------------------------ secondary special rooms

    private void planSecondaryRooms() {
        fit.planSecondarySpecials();
    }

    private void planSaucerRooms() {
        fit.planSaucerSpecials();
    }

    // ------------------------------------------------------------------ airlocks

    private void planAirlocks() {
        double cz = shape.saucer().cz();
        double reach = shape.saucer().radius() + 4;
        int floor = shape.rimDeckFloor();
        // The saucer's four: where the fore, port, aft and starboard avenues meet the rim.
        airlocks.add(fit.saucerAirlock("Bow airlock", BlockFacing.SOUTH, BlockFacing.EAST, -1,
                (int) Math.floor(cz + reach), floor));
        airlocks.add(fit.saucerAirlock("Port rim airlock", BlockFacing.EAST, BlockFacing.SOUTH,
                (int) Math.floor(reach), czi - 1, floor));
        airlocks.add(fit.saucerAirlock("Starboard rim airlock", BlockFacing.WEST, BlockFacing.SOUTH,
                -(int) Math.floor(reach), czi - 1, floor));
        airlocks.add(fit.saucerAirlock("Aft rim airlock", BlockFacing.NORTH, BlockFacing.EAST, -1,
                (int) Math.floor(cz - reach), floor));
        airlocks.addAll(fit.secondaryAirlocks());
        airlocks.addAll(fit.nacelleAirlocks());
        for (AirlockModule lock : airlocks) {
            keepOut.add(lock.box());
        }
    }

    // ------------------------------------------------------------------ decks

    private void planDecks() {
        TreeMap<Integer, List<CoscoShape.Region>> byFloor = new TreeMap<>(Comparator.reverseOrder());
        for (Room room : rooms) {
            int floor = floorOfDeck(room.deck());
            List<CoscoShape.Region> parts = byFloor.computeIfAbsent(floor, f -> new ArrayList<>());
            if (!parts.contains(room.region())) {
                parts.add(room.region());
            }
        }
        for (StairwellView well : stairwells()) {
            for (int f = well.lowFloor(); f <= well.highFloor(); f += CoscoSpec.DECK_PITCH) {
                byFloor.computeIfAbsent(f, k -> new ArrayList<>());
            }
        }
        for (var entry : byFloor.entrySet()) {
            List<CoscoShape.Region> parts = new ArrayList<>(entry.getValue());
            parts.sort(Comparator.naturalOrder());
            deckList.add(new Deck(deckNumber(entry.getKey()), entry.getKey(), List.copyOf(parts)));
        }
    }

    /**
     * A one-line summary of the plan's size, for a test's log.
     *
     * @return the summary
     */
    public String summary() {
        return String.format(Locale.ROOT, "%d decks, %d rooms, %d zones, %d stairwells, %d airlocks, %d reservations,"
                        + " %d lift banks", deckList.size(), rooms.size(), zoneList.size(), stairwells.size(),
                airlocks.size(), ledger.all().size(), liftBanks.size());
    }

    List<CoscoFeature> features() {
        return features;
    }

    /**
     * What the plan left out because the hull was too small for it: nothing at the design length,
     * where the tests hold it to that.
     *
     * @return the omissions
     */
    public List<String> omissions() {
        return Collections.unmodifiableList(notes);
    }

    /**
     * The rooms the plan gave a purpose to that never stood: a computer core merged out of the saucer's rings and
     * then refused every anchor, a shield generator room whose door found no walkable ring. Named so that a
     * missing room is never a surprise.
     *
     * @return those assignments, with the place each was made for
     */
    public List<String> unplacedRooms() {
        return Collections.unmodifiableList(fit.unplaced);
    }

    /**
     * What a compact plan moved or trimmed to keep a room it was asked for: a shield generator room on the
     * other half of its sector where a merged room stands, a computer core with the decks the hull can hold.
     * Each entry names the room, where it went and why. The Cosco's list is empty.
     *
     * @return those adaptations
     */
    public List<String> adaptations() {
        return Collections.unmodifiableList(fit.adaptations);
    }

    /**
     * Rooms with furniture templates that no template fits, by room kind: the rooms left bare. A room kind with
     * no templates at all is not counted. Empty when every furnishable room has furniture.
     */
    final Map<String, Integer> bareRooms = new TreeMap<>();

    /** @return the rooms left bare, by room kind, in kind order */
    public Map<String, Integer> bareRooms() {
        return Collections.unmodifiableMap(bareRooms);
    }

    /**
     * The exterior sites the plan wanted and refused, each named with the reason: where a phaser ring, a
     * point-defence row or a sensor fell on skin that would not take it. A refusal is not itself a fault (a
     * ring of sixteen may seat fifteen); it is the account of what a count is short by.
     *
     * @return the refusals
     */
    public List<String> refusals() {
        return Collections.unmodifiableList(fit.refusals());
    }
}
