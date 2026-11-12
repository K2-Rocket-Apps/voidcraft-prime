package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Fits the Cosco out: finds every room the plans make, decides what each is for, places the special
 * rooms, furnishes, gives every pressure zone its life-support and gravity cells, and stacks the
 * turbolift lobbies. Exterior sites and airlocks are {@link LayoutExterior}'s.
 */
final class LayoutFit {

    /** A room found in a plan, before it is registered. */
    record Slot(CoscoShape.Region region, int floor, BlockCell anchor, BlockFacing doorward,
            Predicate<BlockCell> member, String place) {
    }

    /** A template stamped into a room. */
    record Placement(Blueprint template, BlockCell origin) {
    }

    final CoscoLayout layout;
    final LayoutExterior exterior;
    private final Map<String, CoscoRooms.Kind> assigned = new HashMap<>();
    private final Map<String, String> names = new HashMap<>();
    /** The assignment keys a registered room took, so a room that was assigned and never stood can be named. */
    private final Set<String> consumedAssignments = new HashSet<>();
    /** Rooms the plan assigned a purpose to that never became rooms: where a purpose had no place to stand. */
    final List<String> unplaced = new ArrayList<>();
    /** What a compact plan moved or trimmed to keep a required room, each with the reason. */
    final List<String> adaptations = new ArrayList<>();
    private final List<SaucerRequest> saucerRequests = new ArrayList<>();
    private final List<SecondaryRequest> secondaryRequests = new ArrayList<>();
    private final Map<String, String> unplacedWhy = new HashMap<>();
    private final Map<CoscoLayout.Room, Slot> slotOf = new LinkedHashMap<>();
    final List<Placement> placements = new ArrayList<>();
    final Set<BlockCell> reservedInterior = new HashSet<>();
    private final Map<String, Blueprint> turnedCache = new HashMap<>();
    private final Map<CoscoShape.Region, Integer> roomCounter = new EnumMap<>(CoscoShape.Region.class);
    final List<SaucerPlan.Merge> saucerMerges = new ArrayList<>();
    private BridgeDeck bridgeDeck;

    LayoutFit(CoscoLayout layout) {
        this.layout = layout;
        this.exterior = new LayoutExterior(layout, this);
    }

    /** @return every exterior site the plan refused, named, with why */
    List<String> refusals() {
        return exterior.refusals();
    }

    AirlockModule saucerAirlock(String name, BlockFacing out, BlockFacing along, int x, int z, int floor) {
        return exterior.saucerAirlock(name, out, along, x, z, floor);
    }

    List<AirlockModule> secondaryAirlocks() {
        return exterior.secondaryAirlocks();
    }

    List<AirlockModule> nacelleAirlocks() {
        return exterior.nacelleAirlocks();
    }

    void planExterior() {
        exterior.planExterior();
    }

    void planChannels() {
        exterior.planChannels();
    }

    static int engineeringZone(SecondaryPlan secondary) {
        return Math.max(1, secondary.zoneCount() / 2 - 1);
    }

    // ------------------------------------------------------------------ registration helpers

    void register(CoscoRooms.Kind kind, String name, BlockCell anchor, CoscoShape.Region region, Slot slot) {
        int deck = layout.deckNumber(CoscoSpec.floorOf(anchor.y() - 1));
        int zone = layout.zoneOf(anchor.x(), anchor.y(), anchor.z());
        int count = roomCounter.merge(region, 1, Integer::sum);
        String id = region.name().toLowerCase(Locale.ROOT) + "-" + deck + "-" + count;
        CoscoLayout.Room room = new CoscoLayout.Room(id, kind, name, deck, zone, anchor, region);
        layout.rooms.add(room);
        if (slot != null) {
            slotOf.put(room, slot);
        }
    }

    void reserve(CoscoLayout.ReservationKind kind, String label, BlockCell cell, BlockFacing facing,
            BlockCell access, String group) {
        int zone = layout.interiorAt(cell.x(), cell.y(), cell.z()) ? layout.zoneOf(cell.x(), cell.y(), cell.z()) : 0;
        layout.ledger.add(new CoscoLayout.Reservation(kind, label, cell, Optional.ofNullable(facing), zone,
                Optional.ofNullable(access), group));
        if (layout.interiorAt(cell.x(), cell.y(), cell.z())) {
            reservedInterior.add(cell);
        }
    }

    private static String key(CoscoShape.Region region, int floor, String place) {
        return region + "@" + floor + "@" + place;
    }

    void assign(CoscoShape.Region region, int floor, String place, CoscoRooms.Kind kind, String name) {
        assigned.put(key(region, floor, place), kind);
        if (name != null) {
            names.put(key(region, floor, place), name);
        }
    }

    // ------------------------------------------------------------------ deck 1

    void registerBridgeDeck(BridgeDeck deck) {
        this.bridgeDeck = deck;
        register(CoscoRooms.Kind.BRIDGE, "Main Bridge", deck.bridgeAnchor(), CoscoShape.Region.BRIDGE, null);
        register(CoscoRooms.Kind.READY_ROOM, "Captain's Ready Room", deck.readyRoomAnchor(), CoscoShape.Region.BRIDGE,
                null);
        register(CoscoRooms.Kind.CONFERENCE, "Observation and Conference Room", deck.conferenceAnchor(),
                CoscoShape.Region.BRIDGE, null);
        for (BridgeDeck.ConsoleCell console : deck.consoles()) {
            reserve(CoscoLayout.ReservationKind.CONSOLE, console.role(), console.cell(), console.facing(),
                    console.operator(), "Main Bridge");
        }
        for (BlockCell cell : deck.viewscreen()) {
            reserve(CoscoLayout.ReservationKind.VIEWSCREEN, "Main viewscreen", cell, BlockFacing.NORTH, null,
                    "Main Bridge");
        }
        reserve(CoscoLayout.ReservationKind.HULL_CAMERA, "Main viewscreen camera", deck.cameraCell(),
                BlockFacing.SOUTH, null, "Main Bridge");
    }

    // ------------------------------------------------------------------ the saucer's special rooms

    void planSaucerSpecials() {
        SaucerPlan plan = layout.saucer;
        CoscoShape shape = layout.shape();
        List<SaucerPlan.Band> bands = plan.bands();
        List<Integer> pairIn = new ArrayList<>();
        int rim = -1;
        for (SaucerPlan.Band band : bands) {
            if (band.type() == SaucerPlan.BandType.ROOMS_IN) {
                pairIn.add(band.index());
            }
            if (band.type() == SaucerPlan.BandType.RIM_ROOMS) {
                rim = band.index();
            }
        }
        int rimLo = shape.rimDeckFloor();
        int rimHi = rimLo + CoscoSpec.DECK_PITCH;
        int crown = shape.crownDeckFloor();
        double zoneRadius = plan.zoneRadius();
        int pairs = pairIn.size();
        // A pair merged across its back wall must not be the pair whose back wall is a zone boundary.
        List<Integer> mergeablePairs = new ArrayList<>();
        for (int in : pairIn) {
            if (Double.isNaN(zoneRadius) || Math.abs(bands.get(in + 1).r0() - zoneRadius) > 0.01) {
                mergeablePairs.add(in);
            }
        }
        int outerPair = mergeablePairs.isEmpty() ? -1 : mergeablePairs.get(mergeablePairs.size() - 1);
        int innerPair = mergeablePairs.isEmpty() ? -1 : mergeablePairs.get(0);
        // Rim rooms two decks tall: the observation lounge forward and the arboretum to port, both behind
        // the rim's windows.
        for (int half = 0; half <= 1; half++) {
            String side = half == 0 ? " (starboard)" : " (port)";
            saucerMerge(List.of(rimLo, rimHi), rim, rim, 0, half, CoscoRooms.Kind.OBSERVATION_LOUNGE,
                    "Observation Lounge" + side, true);
            saucerMerge(List.of(rimLo, rimHi), rim, rim, 2, half, CoscoRooms.Kind.ARBORETUM,
                    "Arboretum" + (half == 0 ? " (fore)" : " (aft)"), true);
            saucerMerge(List.of(rimLo), rim, rim, 6, half, CoscoRooms.Kind.LOUNGE,
                    "Crew Lounge" + (half == 0 ? " (aft)" : " (fore)"), false);
        }
        // The impulse deck on the trailing edge: impulse engineering, two decks under its roof.
        for (int half = 0; half <= 1; half++) {
            saucerMerge(List.of(crown - 2 * CoscoSpec.DECK_PITCH, crown - CoscoSpec.DECK_PITCH), rim, rim, 4, half,
                    CoscoRooms.Kind.IMPULSE_ENGINEERING,
                    "Impulse Engineering" + (half == 0 ? " (port)" : " (starboard)"), false);
        }
        if (outerPair >= 0) {
            saucerMerge(List.of(rimHi), outerPair, outerPair + 2, 6, 0, CoscoRooms.Kind.MESS_HALL, "Mess Hall", false);
            saucerMerge(List.of(rimHi), outerPair, outerPair + 2, 2, 1, CoscoRooms.Kind.SICKBAY, "Sickbay", false);
            saucerMerge(List.of(rimLo), outerPair, outerPair + 2, 3, 0, CoscoRooms.Kind.REACTOR_PLANT,
                    "Reactor Plant 4 (port)", false);
            saucerMerge(List.of(rimLo), outerPair, outerPair + 2, 5, 1, CoscoRooms.Kind.REACTOR_PLANT,
                    "Reactor Plant 5 (starboard)", false);
        }
        if (innerPair >= 0) {
            saucerMerge(List.of(rimLo, rimHi), innerPair, innerPair + 2, 4, 1, CoscoRooms.Kind.STELLAR_CARTOGRAPHY,
                    "Stellar Cartography", false);
            saucerMerge(List.of(rimLo - CoscoSpec.DECK_PITCH, rimLo, rimHi), innerPair, innerPair + 2, 0, 1,
                    CoscoRooms.Kind.COMPUTER_CORE, "Computer Core", false);
            saucerMerge(List.of(crown - CoscoSpec.DECK_PITCH), innerPair + 2, innerPair + 2, 0, 0,
                    CoscoRooms.Kind.CAPTAINS_QUARTERS, "Captain's Quarters", false);
        }
        // Fore torpedo rooms behind the rim, their tubes looking dead ahead.
        saucerMerge(List.of(rimLo), rim, rim, 1, 0, CoscoRooms.Kind.TORPEDO_ROOM, "Forward Torpedo Room (port)", false);
        saucerMerge(List.of(rimLo), rim, rim, 7, 1, CoscoRooms.Kind.TORPEDO_ROOM, "Forward Torpedo Room (starboard)",
                false);
        // Single rooms given a purpose: transporters, shield generators, escape pods.
        if (!pairIn.isEmpty()) {
            for (int sector : new int[] {1, 3, 5, 7}) {
                assignSaucer(rimHi, pairIn.get(0), sector, 0, 0, CoscoRooms.Kind.TRANSPORTER_ROOM,
                        "Transporter Room " + (sector + 1) / 2);
            }
        }
        for (int sector : new int[] {0, 2, 4, 6}) {
            int band = pairs > 0 ? pairIn.get(pairs - 1) + 2 : rim;
            assignSaucer(rimLo, band, sector, 1, 0, CoscoRooms.Kind.SHIELD_GENERATOR,
                    "Shield Generator Room " + (sector / 2 + 1));
        }
        for (int sector : new int[] {1, 3, 5, 7}) {
            for (int half = 0; half <= 1; half++) {
                if ((sector == 1 && half == 0) || (sector == 7 && half == 1)) {
                    continue;
                }
                assignSaucer(rimHi, rim, sector, half, 1, CoscoRooms.Kind.ESCAPE_POD_BAY, null);
            }
        }
        // The observation lounge and the arboretum see out through the rim's full height.
        double r = shape.saucer().radius();
        for (int sector : new int[] {0, 2}) {
            double bearing = SaucerPlan.avenueBearing(sector);
            int cx = (int) Math.round(r * Math.sin(bearing));
            int cz = (int) Math.round(shape.saucer().cz() + r * Math.cos(bearing));
            int span = (int) Math.ceil(r * Math.sin(SaucerPlan.HALF_SECTOR)) + 2;
            layout.bigWindows.add(BlockRegion.between(new BlockCell(cx - span, rimLo, cz - span),
                    new BlockCell(cx + span, rimHi + CoscoSpec.DECK_PITCH, cz + span)));
        }
    }

    /** Whether a merged room's anchor cell on one deck can be stood on. */
    private boolean mergeStands(int firstBand, int sector, int half, int floor) {
        SaucerPlan plan = layout.saucer;
        SaucerPlan.Band band = plan.bands().get(firstBand);
        double anchorR = band.type() == SaucerPlan.BandType.ROOMS_OUT ? band.r1() - 1.0 : band.r0() + 1.0;
        double phi = plan.slotCentre(band, 0);
        int[] xz = plan.cellAt(SaucerPlan.avenueBearing(sector) + (half == 1 ? phi : -phi), anchorR);
        return layout.standable(xz[0], floor + 1, xz[1]);
    }

    static String slotPlace(int band, int sector, int half, int slot) {
        return "b" + band + "s" + sector + "h" + half + "i" + slot;
    }

    private void saucerMerge(List<Integer> floors, int firstBand, int lastBand, int sector, int half,
            CoscoRooms.Kind kind, String name, boolean windows) {
        if (firstBand < 0) {
            return;
        }
        if (layout.shape().tuning().compactPlan()) {
            // A thinner saucer has no hull under its lowest deck here: the room keeps the decks that stand.
            List<Integer> standing = new ArrayList<>(floors);
            while (!standing.isEmpty() && !mergeStands(firstBand, sector, half, standing.get(0))) {
                standing.remove(0);
            }
            if (standing.size() != floors.size()) {
                if (standing.isEmpty()) {
                    layout.notes.add(name + " has no deck the hull can hold at its place in the saucer");
                    return;
                }
                adaptations.add(name + " has " + standing.size() + " of its " + floors.size()
                        + " decks: the saucer's hull is too thin for the lowest");
                floors = standing;
            }
        }
        SaucerPlan.Merge merge = new SaucerPlan.Merge(List.copyOf(floors), firstBand, lastBand, sector, half);
        layout.saucer.merge(merge);
        saucerMerges.add(merge);
        if (kind == CoscoRooms.Kind.REACTOR_PLANT || kind == CoscoRooms.Kind.IMPULSE_ENGINEERING
                || kind == CoscoRooms.Kind.TORPEDO_ROOM) {
            // Armour over the plants and magazines: the hull shell round the room is three layers.
            layout.belts.add(grow(layout.saucer.mergeBox(merge), 6, 10));
        }
        assign(CoscoShape.Region.SAUCER, floors.get(0), "m" + slotPlace(firstBand, sector, half, 0), kind, name);
    }

    // ------------------------------------------------------------------ the secondary hull's special rooms

    void planSecondarySpecials() {
        SecondaryPlan plan = layout.secondary;
        CoscoShape shape = layout.shape();
        CoscoShape.Ellipsoid hull = shape.secondary();
        int zones = plan.zoneCount();
        int equator = CoscoSpec.nearestFloor(hull.cy() - 2.5);
        int maxHalf = (int) Math.ceil(hull.rx()) + 3;
        // The main shuttle bay: three decks tall at the stern, its door in the transom.
        double transomY = hull.centreYAt(-1.0);
        int bayFloor = CoscoSpec.nearestFloor(transomY - 6.5);
        // The aft torpedo room stands on the bay's roof, under the belt that armours it; where the hull
        // over the stern is too low for it there, the bay goes down a deck.
        int naturalBayFloor = bayFloor;
        for (int tries = 0; tries < 2 && !aftTorpedoDeckFits(plan, bayFloor + 3 * CoscoSpec.DECK_PITCH); tries++) {
            bayFloor -= CoscoSpec.DECK_PITCH;
        }
        // Three decks tall, as she is. A compact hull whose stern is too low to put the torpedo room over a bay
        // that tall would put the bay down where the transom curves away and no door can be cut, so it keeps
        // the bay at its natural floor, two decks tall, and stands the torpedo room on it a deck lower.
        int bayRise = 2;
        if (layout.shape().tuning().compactPlan() && bayFloor != naturalBayFloor) {
            // Her stern is lower still: a bay one deck tall, as high as the door, under a torpedo room one deck up.
            bayFloor = naturalBayFloor;
            bayRise = aftTorpedoDeckFits(plan, naturalBayFloor + 2 * CoscoSpec.DECK_PITCH) ? 1 : 0;
            adaptations.add(bayRise == 0
                    ? "the main shuttle bay is one deck tall: her stern is too low to stand the aft "
                            + "torpedo room over a taller one"
                    : "the main shuttle bay is two decks tall: her stern is too low to stand the aft "
                            + "torpedo room over a bay of three");
        }
        int[] sternRows = plan.roomRows(0);
        int bayFront = sternRows[1] + 1;
        BoxRoom bay = new BoxRoom("Main Shuttle Bay", CoscoRooms.Kind.SHUTTLE_BAY, -maxHalf, maxHalf - 1,
                plan.stern() - 1, bayFront, bayFloor, bayFloor + bayRise * CoscoSpec.DECK_PITCH, true);
        bay.doorway(-1, bayFront, bayFloor, true);
        if (bayRise > 0) {
            bay.doorway(-1, bayFront, bayFloor + bayRise * CoscoSpec.DECK_PITCH, true);
        }
        int galleryFrom = bayFront - 4;
        bay.fit(c -> bayFittings(c, bay, galleryFrom));
        addBox(bay, new BlockCell(-1, bayFloor + 1, bayFront - 3));
        exterior.bayDoor(bay, plan.stern());
        // The aft torpedo room above the bay, its tubes in the transom over the bay door.
        int torpedoFloor = bayFloor + (bayRise + 1) * CoscoSpec.DECK_PITCH;
        BoxRoom torpedo = new BoxRoom("Aft Torpedo Room", CoscoRooms.Kind.TORPEDO_ROOM, -10, 9, plan.stern() - 1,
                plan.stern() + 12, torpedoFloor, torpedoFloor, true);
        torpedo.doorway(-1, plan.stern() + 12, torpedoFloor, true);
        addBox(torpedo, new BlockCell(-1, torpedoFloor + 1, plan.stern() + 11));
        exterior.aftTubes(torpedo);
        // The side hangars, two decks tall behind doors in the flanks.
        if (zones > 2) {
            int zone = 1;
            int[] first = plan.roomSpan(zone, 1);
            int[] last = plan.roomSpan(zone, Math.min(plan.roomsIn(zone) - 1, 2));
            int floor = equator - CoscoSpec.DECK_PITCH;
            if (plan.hasSideCorridors(floor, first[0]) && plan.hasSideCorridors(floor + CoscoSpec.DECK_PITCH, first[0])
                    && plan.hasSideCorridors(floor, last[1])) {
                for (boolean port : new boolean[] {true, false}) {
                    int x0 = port ? SecondaryPlan.SIDE_OUTER + 1 : -SecondaryPlan.SIDE_OUTER - 2;
                    int x1 = port ? maxHalf : -maxHalf - 1;
                    BoxRoom hangar = new BoxRoom(port ? "Port Hangar" : "Starboard Hangar", CoscoRooms.Kind.HANGAR, x0,
                            x1, first[0] - 1, last[1] + 1, floor, floor + CoscoSpec.DECK_PITCH, true);
                    int mid = (first[0] + last[1]) / 2;
                    hangar.doorway(x0, mid, floor, false);
                    hangar.doorway(x0, mid, floor + CoscoSpec.DECK_PITCH, false);
                    hangar.fit(c -> hangarFittings(c, hangar));
                    addBox(hangar, new BlockCell(port ? x0 + 1 : x0 - 1, floor + 1, mid));
                    exterior.hangarDoor(hangar, port);
                }
            }
        }
        // Main engineering: three decks tall amidships, the warp core's shaft through every deck.
        int eng = engineeringZone(plan);
        int[] engRows = plan.roomRows(eng);
        int engLast = Math.min(plan.roomsIn(eng) - 1, 2);
        int engFront = plan.roomSpan(eng, engLast)[1] + 1;
        if (layout.shape().tuning().compactPlan()) {
            // A short frame's third room is its last, and the hall's forward wall would stand on the next
            // bulkhead's door row, where no door can be cut; the wall stays inside the frame.
            engFront = Math.min(engFront, engRows[1]);
        }
        // Three decks amidships, the middle one on the equator. A short hull's hall is a deck taller and a deck lower:
        // her fourth deck is the deck under it, which no stair of her frame could otherwise reach.
        int hallTop = layout.shape().tuning().compactPlan() ? 3 : 2;
        int engFloor = equator - (hallTop == 3 ? 2 : 1) * CoscoSpec.DECK_PITCH;
        BoxRoom engineering = new BoxRoom("Main Engineering", CoscoRooms.Kind.MAIN_ENGINEERING,
                -SecondaryPlan.SIDE_INNER, SecondaryPlan.SIDE_INNER - 1, engRows[0] - 1, engFront, engFloor,
                engFloor + hallTop * CoscoSpec.DECK_PITCH, true);
        engineering.doorway(-1, engRows[0] - 1, engFloor, true);
        engineering.doorway(-1, engFront, engFloor, true);
        if (layout.shape().tuning().compactPlan()) {
            // Without side corridors to join them, the frames fore and aft of a short hall meet only through it:
            // a way through its aft and forward walls at each gallery level carries every deck across.
            for (int level = 1; level <= hallTop; level++) {
                engineering.doorway(-1, engRows[0] - 1, engFloor + level * CoscoSpec.DECK_PITCH, true);
                engineering.doorway(-1, engFront, engFloor + level * CoscoSpec.DECK_PITCH, true);
            }
        }
        int engMid = (engRows[0] + engFront) / 2;
        for (int level = 0; level <= hallTop; level++) {
            int f = engFloor + level * CoscoSpec.DECK_PITCH;
            engineering.doorway(-SecondaryPlan.SIDE_INNER, engMid - 6, f, false);
            engineering.doorway(SecondaryPlan.SIDE_INNER - 1, engMid - 6, f, false);
            engineering.doorway(-SecondaryPlan.SIDE_INNER, engMid + 6, f, false);
            engineering.doorway(SecondaryPlan.SIDE_INNER - 1, engMid + 6, f, false);
        }
        layout.belts.add(grow(engineering.box(), 14, 40));
        WarpCore core = new WarpCore(layout, engineering, engMid);
        engineering.fit(c -> engineeringFittings(c, engineering, core));
        addBox(engineering, new BlockCell(-1, engFloor + 1, engRows[0] + 1));
        layout.features.add(core);
        layout.keepOut.add(core.box());
        core.reserve(this);
        // The battle bridge: the top full deck of the frame aft of engineering.
        planBattleBridge(plan, 1);
        // Reactor plants 2 and 3 in the secondary hull, and deflector control behind the dish.
        planSecondaryPlant(plan, 1, equator, true, "Reactor Plant 2");
        planSecondaryPlant(plan, zones - 2, equator - CoscoSpec.DECK_PITCH, false, "Reactor Plant 3");
        planDeflectorControl(plan, zones - 1);
        // Cargo holds low in the forward frames, to starboard of the neck's tower.
        for (int zone : new int[] {zones - 3, zones - 2}) {
            if (zone > eng) {
                planCargoHold(plan, zone);
            }
        }
        // Rooms given a purpose.
        assignSecondary(1, equator, 1, 3, CoscoRooms.Kind.SHIELD_GENERATOR, "Shield Generator Room 5");
        assignSecondary(zones - 2, equator, 2, 3, CoscoRooms.Kind.SHIELD_GENERATOR, "Shield Generator Room 6");
        assignSecondary(eng, equator, 1, 2, CoscoRooms.Kind.ESCAPE_POD_BAY, null);
        assignSecondary(eng, equator, 1, 3, CoscoRooms.Kind.ESCAPE_POD_BAY, null);
        assignSecondary(eng + 1, equator, 2, 2, CoscoRooms.Kind.ESCAPE_POD_BAY, null);
        assignSecondary(eng + 1, equator, 2, 3, CoscoRooms.Kind.ESCAPE_POD_BAY, null);
    }

    private void assignSecondary(int zone, int floor, int index, int column, CoscoRooms.Kind kind, String name) {
        assign(CoscoShape.Region.SECONDARY, floor, secondaryPlace(zone, index, column), kind, name);
        secondaryRequests.add(new SecondaryRequest(floor, zone, index, column, kind, name));
    }

    private void assignSaucer(int floor, int band, int sector, int half, int slot, CoscoRooms.Kind kind,
            String name) {
        assign(CoscoShape.Region.SAUCER, floor, slotPlace(band, sector, half, slot), kind, name);
        saucerRequests.add(new SaucerRequest(floor, band, sector, half, slot, kind, name));
    }

    /** A saucer room given a purpose, where the plan wanted it. */
    private record SaucerRequest(int floor, int band, int sector, int half, int slot, CoscoRooms.Kind kind,
            String name) {
    }

    /** A secondary hull room given a purpose, where the plan wanted it. */
    private record SecondaryRequest(int floor, int zone, int index, int column, CoscoRooms.Kind kind, String name) {
    }

    /**
     * Gives a room its purpose somewhere it can be built when the place the plan named cannot hold one.
     * Only a compact plan does it: on the Cosco the assignments are exactly where they always were. The
     * room moves to the nearest free site of its own kind of space, and the move is recorded.
     */
    private void relocateAssignments() {
        SaucerPlan sPlan = layout.saucer;
        for (SaucerRequest request : saucerRequests) {
            SaucerPlan.Band band = sPlan.bands().get(request.band());
            if (saucerSiteFree(request, band, request.sector(), request.half(), request.slot())) {
                continue;
            }
            String why = sPlan.mergeAt(request.floor(), band.index(), request.sector(), request.half()) != null
                    ? "a merged room stands there"
                    : saucerSite(band, request.floor(), request.sector(), request.half(), request.slot(), null).why();
            String old = slotPlace(request.band(), request.sector(), request.half(), request.slot());
            int[][] tries = {{0, 1}, {1, 0}, {-1, 0}, {1, 1}, {-1, 1}, {2, 0}, {-2, 0}};
            for (int[] t : tries) {
                int sector = Math.floorMod(request.sector() + t[0], SaucerPlan.SECTORS);
                int half = t[1] == 1 ? 1 - request.half() : request.half();
                if (saucerSiteFree(request, band, sector, half, request.slot())) {
                    move(CoscoShape.Region.SAUCER, request.floor(), old,
                            slotPlace(request.band(), sector, half, request.slot()), request.kind(), request.name(),
                            why);
                    break;
                }
            }
        }
        SecondaryPlan plan = layout.secondary;
        for (SecondaryRequest request : secondaryRequests) {
            if (secondarySiteFree(request.floor(), request.zone(), request.index(), request.column(),
                    request.zone(), request.index(), request.column())) {
                continue;
            }
            String old = secondaryPlace(request.zone(), request.index(), request.column());
            String why = secondarySite(request.floor(), request.zone(), request.index(), request.column()).why();
            boolean moved = false;
            for (int dz = 0; dz < plan.zoneCount() && !moved; dz++) {
                for (int sign = -1; sign <= 1 && !moved; sign += 2) {
                    int zone = request.zone() + sign * dz;
                    if (zone < 0 || zone >= plan.zoneCount() || dz == 0 && sign == 1) {
                        continue;
                    }
                    for (int di = 0; di < plan.roomsIn(zone) && !moved; di++) {
                        for (int is = -1; is <= 1 && !moved; is += 2) {
                            int index = request.index() + is * di;
                            if (index < 0 || index >= plan.roomsIn(zone) || di == 0 && is == 1) {
                                continue;
                            }
                            // The same column, its twin across the spine, then the inner pair of the hull that is too
                            // narrow for outer rooms at all.
                            int[] columns = {request.column(), request.column() ^ 1, request.column() & 1,
                                (request.column() & 1) ^ 1};
                            for (int column : columns) {
                                if (moved) {
                                    break;
                                }
                                if (secondarySiteFree(request.floor(), zone, index, column, request.zone(),
                                        request.index(), request.column())) {
                                    move(CoscoShape.Region.SECONDARY, request.floor(), old,
                                            secondaryPlace(zone, index, column), request.kind(), request.name(), why);
                                    moved = true;
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private boolean saucerSiteFree(SaucerRequest request, SaucerPlan.Band band, int sector, int half, int slot) {
        boolean original = sector == request.sector() && half == request.half() && slot == request.slot();
        String key = key(CoscoShape.Region.SAUCER, request.floor(), slotPlace(request.band(), sector, half, slot));
        if (!original && assigned.containsKey(key)
                || layout.saucer.mergeAt(request.floor(), band.index(), sector, half) != null) {
            return false;
        }
        return saucerSite(band, request.floor(), sector, half, slot, null).why() == null;
    }

    private boolean secondarySiteFree(int floor, int zone, int index, int column, int zone0, int index0,
            int column0) {
        boolean original = zone == zone0 && index == index0 && column == column0;
        String key = key(CoscoShape.Region.SECONDARY, floor, secondaryPlace(zone, index, column));
        if (!original && assigned.containsKey(key)) {
            return false;
        }
        return secondarySite(floor, zone, index, column).why() == null;
    }

    private void move(CoscoShape.Region region, int floor, String from, String to, CoscoRooms.Kind kind,
            String name, String why) {
        String oldKey = key(region, floor, from);
        assigned.remove(oldKey);
        names.remove(oldKey);
        assign(region, floor, to, kind, name);
        adaptations.add((name == null ? kind.title() : name) + " moved from " + region + " " + from + " to " + to
                + ": " + why);
    }

    static BlockRegion grow(BlockRegion box, int by, int vertical) {
        return BlockRegion.between(box.min().offset(-by, -vertical, -by), box.max().offset(by, vertical, by));
    }

    void addBox(BoxRoom room, BlockCell anchor) {
        layout.boxRooms.add(room);
        layout.features.add(room);
        layout.keepOut.add(room.box());
        CoscoShape.Region region = layout.shape().regionOf(anchor.x(), anchor.y(), anchor.z());
        register(room.kind(), room.name(), anchor, region == null ? CoscoShape.Region.SECONDARY : region, null);
    }

    /**
     * The battle bridge's viewscreen (ADR-0083): its whole front wall between the two doorways that keep the
     * deck walkable fore and aft past it, deck to deckhead — twelve by four, where Issue #215's was eight by
     * three. The room is one deck under the secondary hull's top skin, so four is as tall as it can be.
     */
    static final int BATTLE_SCREEN_LEFT = -6;
    static final int BATTLE_SCREEN_RIGHT = 5;
    static final int BATTLE_SCREEN_TOP = 4;

    private void planBattleBridge(SecondaryPlan plan, int zone) {
        // Her frame aft of engineering, as it always was. A compact hull whose frame cannot hold the bridge goes
        // on forward, into the frames past engineering, where reclaiming a frame's own stairwell strands nothing:
        // the aft frames have no stair but the one beside them, and engineering's walls shut the decks above its
        // floor, so a stair taken from the frame aft of engineering would take a way up from every aft deck.
        boolean compact = layout.shape().tuning().compactPlan();
        List<Integer> frames = new ArrayList<>();
        if (compact) {
            // The frames forward of engineering first, the farthest first: a bridge aft of the hall would stand across
            // the spine her decks above its floor reach the stern by, and the hall's top gallery is no way past it.
            for (int forward = plan.zoneCount() - 2; forward > LayoutFit.engineeringZone(plan); forward--) {
                frames.add(forward);
            }
        }
        frames.add(zone);
        StringBuilder why = new StringBuilder();
        for (int frame : frames) {
            if (placeBattleBridgeIn(plan, frame, compact, frame > LayoutFit.engineeringZone(plan), why)) {
                return;
            }
        }
        layout.notes.add("no deck of frame " + (zone + 1) + " holds the battle bridge (" + why + ")");
    }

    /** Tries the battle bridge in one frame, in its second room and (compact) its first; true once it is placed. */
    private boolean placeBattleBridgeIn(SecondaryPlan plan, int zone, boolean compact, boolean mayReclaim,
            StringBuilder why) {
        int[] span = plan.roomSpan(zone, Math.min(1, plan.roomsIn(zone) - 1));
        int[] starts = compact ? new int[] {span[0] - 1, plan.roomRows(zone)[0] - 1} : new int[] {span[0] - 1};
        for (int attempt = 0; attempt < starts.length; attempt++) {
            int z0 = starts[attempt];
            int z1 = z0 + 16;
            for (int floor = 97; floor >= 7; floor -= CoscoSpec.DECK_PITCH) {
                boolean ok = true;
                String blocked = null;
                for (int x = -9; x <= 8 && ok; x++) {
                    for (int z = z0; z <= z1 && ok; z++) {
                        ok = layout.interiorAt(x, floor + 1, z) && layout.interiorAt(x, floor + 3, z)
                                && layout.shape().regionOf(x, floor + 3, z) == CoscoShape.Region.SECONDARY;
                        if (!ok) {
                            blocked = "frame " + (zone + 1) + " deck " + floor + ": no room at "
                                    + new BlockCell(x, floor + 1, z);
                        }
                    }
                }
                if (!ok) {
                    if (floor <= layout.shape().secondary().cy() + 12
                            && floor >= layout.shape().secondary().cy() - 14) {
                        why.append(why.length() == 0 ? "" : "; ").append(blocked);
                    }
                    continue;
                }
                BoxRoom bridge = new BoxRoom("Battle Bridge", CoscoRooms.Kind.BATTLE_BRIDGE, -10, 9, z0, z1, floor,
                        floor, true);
                if (layout.boxRooms.stream().anyMatch(room -> CoscoLayout.overlaps(room.box(), bridge.box()))) {
                    why.append(why.length() == 0 ? "" : "; ").append("frame ").append(zone + 1).append(" deck ")
                            .append(floor).append(": another room stands there");
                    continue;
                }
                List<Stairwell> reclaimed = attempt == 0 || !mayReclaim ? List.of()
                        : frameStairsCrossing(zone, bridge.box(), floor);
                layout.stairwells.removeAll(reclaimed);
                if (!clearOfStairwells(bridge.box(), floor)) {
                    layout.stairwells.addAll(reclaimed);
                    why.append(why.length() == 0 ? "" : "; ").append("frame ").append(zone + 1).append(" deck ")
                            .append(floor).append(": a stairwell crosses it");
                    continue;
                }
                for (Stairwell well : reclaimed) {
                    layout.keepOut.remove(well.box());
                    layout.notes.add("secondary hull frame " + (zone + 1) + " has no stairwell: the battle bridge"
                            + " stands in its place, and the other frames' stairs serve every deck");
                }
                if (!reclaimed.isEmpty() && compact) {
                    // Her stairless frame joins the next frame's pressure zone, whose stair serves its decks too.
                    layout.zones.absorbFrame(zone);
                    layout.notes.add("secondary hull frame " + (zone + 1)
                            + " has no pressure zone of its own: its decks belong to the frames whose stairs"
                            + " reach them");
                }
                placeBattleBridge(bridge, z0, z1, floor);
                if (compact) {
                    forecourt(plan, zone, z1, floor);
                }
                return true;
            }
        }
        return false;
    }

    /** The frame stairwells of a zone that a box crosses on a deck, which a bridge standing there displaces. */
    private List<Stairwell> frameStairsCrossing(int zone, BlockRegion box, int floor) {
        String name = "Secondary hull stairwell, frame " + (zone + 1);
        List<Stairwell> crossing = new ArrayList<>();
        for (Stairwell well : layout.stairwells) {
            if (well.name().equals(name) && CoscoLayout.overlaps(well.box(), box)) {
                crossing.add(well);
            }
        }
        return crossing;
    }

    /**
     * The open deck in front of a compact hull's battle bridge: the rows between its forward wall and the end of its
     * frame, from the hull's one side to the other. The bridge's two doorways beside its screen open onto it, and
     * the spine's doorway at the end of the frame leads into it, so the deck is walkable fore and aft past the bridge
     * as it is aboard the Cosco, where the rooms beside the spine give the doorways somewhere to lead.
     */
    private void forecourt(SecondaryPlan plan, int zone, int z1, int floor) {
        int last = plan.roomRows(zone)[1];
        if (z1 + 1 > last) {
            return;
        }
        BoxRoom court = new BoxRoom("Battle bridge forecourt", CoscoRooms.Kind.BATTLE_BRIDGE, -10, 9, z1 + 1, last,
                floor, floor, false);
        layout.features.add(court);
        layout.keepOut.add(court.box());
    }

    private void placeBattleBridge(BoxRoom bridge, int z0, int z1, int floor) {
        bridge.doorway(-1, z0, floor, true);
        // The bridge spans the spine, so a way through its forward wall beside the screen keeps the deck
        // walkable fore and aft.
        bridge.doorway(-8, z1, floor, true);
        bridge.doorway(6, z1, floor, true);
        final int f = floor;
        List<BridgeDeck.ConsoleCell> consoles = List.of(
                new BridgeDeck.ConsoleCell("HELM", new BlockCell(-3, f + 1, z1 - 5), BlockFacing.NORTH,
                        new BlockCell(-3, f + 1, z1 - 6)),
                new BridgeDeck.ConsoleCell("TACTICAL", new BlockCell(2, f + 1, z1 - 5), BlockFacing.NORTH,
                        new BlockCell(2, f + 1, z1 - 6)),
                new BridgeDeck.ConsoleCell("CAPTAIN", new BlockCell(0, f + 1, z1 - 10), BlockFacing.NORTH,
                        new BlockCell(0, f + 1, z1 - 11)),
                new BridgeDeck.ConsoleCell("SCIENCE", new BlockCell(-8, f + 1, z1 - 8), BlockFacing.EAST,
                        new BlockCell(-7, f + 1, z1 - 8)),
                new BridgeDeck.ConsoleCell("DAMAGE_CONTROL", new BlockCell(-8, f + 1, z1 - 12), BlockFacing.EAST,
                        new BlockCell(-7, f + 1, z1 - 12)),
                new BridgeDeck.ConsoleCell("ENGINEERING", new BlockCell(7, f + 1, z1 - 8), BlockFacing.WEST,
                        new BlockCell(6, f + 1, z1 - 8)),
                new BridgeDeck.ConsoleCell("VIEWSCREEN", new BlockCell(3, f + 1, z1 - 10), BlockFacing.NORTH,
                        new BlockCell(3, f + 1, z1 - 11)),
                // ADR-0136 D3's Computer Station (the Lumen computer fit-out): Damage Control's mirror to port.
                new BridgeDeck.ConsoleCell("COMPUTER", new BlockCell(7, f + 1, z1 - 12), BlockFacing.WEST,
                        new BlockCell(6, f + 1, z1 - 12)));
        bridge.fit(c -> battleBridgeFittings(c, bridge, consoles));
        addBox(bridge, new BlockCell(-1, floor + 1, z0 + 1));
        for (BridgeDeck.ConsoleCell console : consoles) {
            reserve(CoscoLayout.ReservationKind.CONSOLE, console.role(), console.cell(), console.facing(),
                    console.operator(), "Battle Bridge");
        }
        for (int x = BATTLE_SCREEN_LEFT; x <= BATTLE_SCREEN_RIGHT; x++) {
            for (int level = 1; level <= BATTLE_SCREEN_TOP; level++) {
                reserve(CoscoLayout.ReservationKind.VIEWSCREEN, "Battle bridge viewscreen",
                        new BlockCell(x, floor + level, z1), BlockFacing.NORTH, null, "Battle Bridge");
            }
        }
        layout.belts.add(grow(bridge.box(), 8, 12));
    }

    /** The aft torpedo room's box on a deck: across the stern, from the transom thirteen rows forward. */
    private static BlockRegion aftTorpedoBox(SecondaryPlan plan, int floor) {
        return BlockRegion.between(new BlockCell(-10, floor, plan.stern() - 1),
                new BlockCell(9, floor + CoscoSpec.DECK_AIR, plan.stern() + 12));
    }

    /** Whether the aft torpedo room, armoured, has head room on a deck at its door and at its anchor. */
    private boolean aftTorpedoDeckFits(SecondaryPlan plan, int floor) {
        BlockRegion belt = grow(aftTorpedoBox(plan, floor), 10, 10);
        layout.belts.add(belt);
        boolean fits = layout.standable(-1, floor + 1, plan.stern() + 11)
                && layout.standable(-1, floor + 1, plan.stern() + 13)
                && layout.interiorAt(-1, floor + 3, plan.stern() + 11);
        layout.belts.remove(layout.belts.size() - 1);
        return fits;
    }

    /**
     * Makes room for a one-deck room among the stairwells: a stairwell whose top landing would open
     * inside it stops a deck lower, and one that passes through the room's deck rules the deck out.
     *
     * @param box the room's box
     * @param floor the room's floor
     * @return false when a stairwell passes through the room's deck
     */
    private boolean clearOfStairwells(BlockRegion box, int floor) {
        for (Stairwell well : layout.stairwells) {
            if (CoscoLayout.overlaps(well.box(), box) && well.highFloor() > floor && well.lowFloor() <= floor) {
                return false;
            }
        }
        for (int i = 0; i < layout.stairwells.size(); i++) {
            Stairwell well = layout.stairwells.get(i);
            if (!CoscoLayout.overlaps(well.box(), box) || well.highFloor() != floor) {
                continue;
            }
            int top = floor - CoscoSpec.DECK_PITCH;
            if (top > well.lowFloor()) {
                layout.stairwells.set(i, new Stairwell(well.name(), well.lane(), well.z0(), well.lowFloor(), top,
                        well.doors()));
            } else {
                layout.stairwells.remove(i--);
            }
        }
        return true;
    }

    private void planSecondaryPlant(SecondaryPlan plan, int zone, int floor, boolean port, String name) {
        if (zone < 1 || zone >= plan.zoneCount()) {
            return;
        }
        int[] a = plan.roomSpan(zone, Math.min(1, plan.roomsIn(zone) - 1));
        int[] b = plan.roomSpan(zone, Math.min(2, plan.roomsIn(zone) - 1));
        // From the spine's wall out to the side corridor's, or to the hull on a deck too narrow for one.
        int reach = plan.hasSideCorridors(floor, a[0]) ? SecondaryPlan.SIDE_INNER - 1
                : (int) Math.ceil(plan.hull().rx()) + 1;
        int x0 = port ? SecondaryPlan.SPINE_HI + 1 : -reach - 1;
        int x1 = port ? reach : SecondaryPlan.SPINE_LO - 1;
        if (layout.shape().tuning().compactPlan()) {
            // A short hull is narrower than the side corridor's reach on a deck this low or this near her end: the
            // plant is as wide as the hull is where its cores stand, so they are all in her air.
            int row = (a[0] + b[1]) / 2;
            int inner = port ? x0 : x1;
            while (Math.abs(port ? x1 - inner : inner - x0) > 0 && !(layout.interiorAt(port ? x1 : x0, floor + 1, row)
                    && layout.interiorAt(port ? x1 : x0, floor + 3, row))) {
                if (port) {
                    x1--;
                } else {
                    x0++;
                }
            }
        }
        BoxRoom plant = new BoxRoom(name, CoscoRooms.Kind.REACTOR_PLANT, x0, x1, a[0] - 1, b[1] + 1, floor, floor,
                true);
        int door = port ? x0 : x1;
        plant.doorway(door, a[0] + 1, floor, false);
        plant.doorway(door, b[1] - 2, floor, false);
        int cx = (x0 + x1) / 2;
        int cz = (a[0] + b[1]) / 2;
        // Two banks of two, a cell apart, so neither bus's bank touches the other's (Issue #279).
        List<BlockCell> bankA = List.of(new BlockCell(cx, floor + 1, cz), new BlockCell(cx + 1, floor + 1, cz));
        List<BlockCell> bankB = List.of(new BlockCell(cx, floor + 1, cz + 2), new BlockCell(cx + 1, floor + 1, cz + 2));
        List<BlockCell> cores = new ArrayList<>(bankA);
        cores.addAll(bankB);
        plant.fit(c -> plantFittings(c, plant, cores));
        addBox(plant, new BlockCell(port ? x0 + 1 : x1 - 1, floor + 1, a[0] + 1));
        for (BlockCell cell : cores) {
            if (layout.interiorAt(cell.x(), cell.y(), cell.z())) {
                reserve(CoscoLayout.ReservationKind.REACTOR_CORE, bankA.contains(cell) ? BANK_A : BANK_B, cell, null,
                        null, name);
            }
        }
        layout.belts.add(grow(plant.box(), 12, 30));
    }

    private void planDeflectorControl(SecondaryPlan plan, int zone) {
        CoscoShape.Ellipsoid hull = layout.shape().secondary();
        int floor = CoscoSpec.nearestFloor(hull.dishY() - 2.5);
        int[] rows = plan.roomRows(zone);
        int z1 = rows[1] - 2;
        while (z1 > rows[0] + 8 && !layout.interiorAt(-6, floor + 2, z1)) {
            z1--;
        }
        int z0 = Math.max(rows[0], z1 - 10);
        final int back = z1 - 2;
        BoxRoom control = new BoxRoom("Deflector Control", CoscoRooms.Kind.DEFLECTOR_CONTROL, -7, 6, z0, z1, floor,
                floor, true);
        control.doorway(-1, z0, floor, true);
        control.fit(c -> {
            for (int x = -4; x <= 3; x++) {
                if (x != -1 && x != 0) {
                    stamp(c, x, floor + 1, back, CoscoBlocks.Block.SMOOTH_QUARTZ, null);
                    stamp(c, x, floor + 2, back, Math.floorMod(x, 2) == 0 ? CoscoBlocks.Block.LIGHT_BLUE_GLASS
                            : CoscoBlocks.Block.SEA_LANTERN, null);
                }
            }
        });
        addBox(control, new BlockCell(-1, floor + 1, z0 + 1));
    }

    private void planCargoHold(SecondaryPlan plan, int zone) {
        int[] a = plan.roomSpan(zone, Math.min(1, plan.roomsIn(zone) - 1));
        int[] b = plan.roomSpan(zone, Math.min(2, plan.roomsIn(zone) - 1));
        for (int floor = 7; floor <= 42; floor += CoscoSpec.DECK_PITCH) {
            boolean ok = true;
            for (int x = -12; x <= -4 && ok; x++) {
                for (int z = a[0]; z <= b[1] && ok; z += 3) {
                    ok = layout.interiorAt(x, floor + 1, z) && layout.interiorAt(x, floor + 9, z);
                }
            }
            if (!ok) {
                continue;
            }
            BoxRoom hold = new BoxRoom("Cargo Hold " + (zone + 1), CoscoRooms.Kind.CARGO_HOLD, -40,
                    SecondaryPlan.SPINE_LO - 1, a[0] - 1, b[1] + 1, floor, floor + CoscoSpec.DECK_PITCH, true);
            hold.doorway(SecondaryPlan.SPINE_LO - 1, a[0] + 2, floor, false);
            hold.doorway(SecondaryPlan.SPINE_LO - 1, b[1] - 3, floor, false);
            hold.fit(c -> cargoFittings(c, hold));
            addBox(hold, new BlockCell(SecondaryPlan.SPINE_LO - 2, floor + 1, a[0] + 2));
            return;
        }
    }

    // ------------------------------------------------------------------ fittings of the special rooms

    void stamp(SectionCanvas c, int x, int y, int z, CoscoBlocks.Block block, BlockFacing facing) {
        if (c.contains(x, y, z) && c.interior(x, y, z) && c.isEmpty(x, y, z)
                && !reservedInterior.contains(new BlockCell(x, y, z))) {
            c.set(x, y, z, block, facing);
        }
    }

    private void bayFittings(SectionCanvas c, BoxRoom bay, int galleryFrom) {
        int floor = bay.lowFloor();
        for (int x = Math.max(bay.x0(), c.minX()); x <= Math.min(bay.x1(), c.maxX()); x++) {
            for (int z = Math.max(bay.z0(), c.minZ()); z <= Math.min(bay.z1(), c.maxZ()); z++) {
                // Landing stripes on the bay floor and a lit centreline.
                if (c.contains(x, floor, z) && c.interior(x, floor, z)) {
                    boolean stripe = (x == -9 || x == 8) || (Math.floorMod(z, 12) == 0 && Math.abs(x + 0.5) < 9);
                    boolean centre = (x == -1 || x == 0) && Math.floorMod(z, 3) == 0;
                    if (centre) {
                        c.set(x, floor, z, CoscoBlocks.Block.LIGHT_STRIP);
                    } else if (stripe) {
                        c.set(x, floor, z, Math.floorMod(x + z, 2) == 0 ? CoscoBlocks.Block.YELLOW_CONCRETE
                                : CoscoBlocks.Block.BLACK_CONCRETE);
                    }
                }
                // The control gallery overlooking the bay from its forward wall, on the top deck.
                int top = bay.highFloor();
                if (z >= galleryFrom && z < bay.z1() && c.contains(x, top, z) && c.interior(x, top, z)) {
                    c.set(x, top, z, CoscoBlocks.Block.CATWALK);
                    if (z == galleryFrom && c.contains(x, top + 1, z) && c.interior(x, top + 1, z)) {
                        c.set(x, top + 1, z, CoscoBlocks.Block.GLASS);
                    }
                }
            }
        }
    }

    private void hangarFittings(SectionCanvas c, BoxRoom hangar) {
        int floor = hangar.lowFloor();
        for (int x = Math.max(hangar.x0(), c.minX()); x <= Math.min(hangar.x1(), c.maxX()); x++) {
            for (int z = Math.max(hangar.z0(), c.minZ()); z <= Math.min(hangar.z1(), c.maxZ()); z++) {
                if (c.contains(x, floor, z) && c.interior(x, floor, z) && Math.floorMod(z, 6) == 0) {
                    c.set(x, floor, z, CoscoBlocks.Block.YELLOW_CONCRETE);
                }
            }
        }
    }

    private void engineeringFittings(SectionCanvas c, BoxRoom room, WarpCore core) {
        // Galleries round the hall on its upper decks, three wide inside its walls.
        int levels = (room.highFloor() - room.lowFloor()) / CoscoSpec.DECK_PITCH;
        for (int level = 1; level <= levels; level++) {
            int f = room.lowFloor() + level * CoscoSpec.DECK_PITCH;
            for (int x = Math.max(room.x0(), c.minX()); x <= Math.min(room.x1(), c.maxX()); x++) {
                for (int z = Math.max(room.z0(), c.minZ()); z <= Math.min(room.z1(), c.maxZ()); z++) {
                    int edge = Math.min(Math.min(x - room.x0(), room.x1() - x), Math.min(z - room.z0(), room.z1() - z));
                    if (edge >= 1 && edge <= 3 && c.contains(x, f, z) && c.interior(x, f, z)) {
                        c.set(x, f, z, CoscoBlocks.Block.GRATE);
                        if (edge == 3 && c.contains(x, f + 1, z) && c.interior(x, f + 1, z)
                                && !core.inShaftRing(x, z)) {
                            c.set(x, f + 1, z, CoscoBlocks.Block.GLASS);
                        }
                    }
                }
            }
        }
        // Consoles' desks along the hall floor, clear of the shaft.
        int f = room.lowFloor();
        for (int z = room.z0() + 6; z <= room.z1() - 6; z += 4) {
            if (!core.inShaftRing(-8, z)) {
                stamp(c, -8, f + 1, z, CoscoBlocks.Block.POLISHED_ANDESITE, null);
                stamp(c, 7, f + 1, z, CoscoBlocks.Block.POLISHED_ANDESITE, null);
            }
        }
    }

    private void plantFittings(SectionCanvas c, BoxRoom plant, List<BlockCell> cores) {
        // A grated walkway round the reactor bay: the plant's maintenance corridor.
        int f = plant.lowFloor();
        int cx = cores.get(0).x();
        int cz = cores.get(0).z();
        for (int x = cx - 2; x <= cx + 3; x++) {
            for (int z = cz - 2; z <= cz + 3; z++) {
                if (c.contains(x, f, z) && c.interior(x, f, z)) {
                    c.set(x, f, z, CoscoBlocks.Block.GRATE);
                }
                boolean ring = x == cx - 2 || x == cx + 3 || z == cz - 2 || z == cz + 3;
                if (ring && (x + z) % 3 == 0) {
                    stamp(c, x, f + 4, z, CoscoBlocks.Block.LIGHT_STRIP, null);
                }
            }
        }
    }

    private void cargoFittings(SectionCanvas c, BoxRoom hold) {
        int f = hold.lowFloor();
        for (int x = Math.max(hold.x0() + 2, c.minX()); x <= Math.min(hold.x1() - 3, c.maxX()); x++) {
            for (int z = Math.max(hold.z0() + 2, c.minZ()); z <= Math.min(hold.z1() - 2, c.maxZ()); z++) {
                boolean aisle = Math.floorMod(x, 4) == 0 || Math.floorMod(z, 5) == 0;
                if (!aisle && c.contains(x, f + 1, z) && c.interior(x, f + 1, z) && c.interior(x, f - 1 + 5, z)) {
                    stamp(c, x, f + 1, z, CoscoBlocks.Block.BARREL, null);
                    if (Math.floorMod(x * 7 + z * 3, 3) != 0) {
                        stamp(c, x, f + 2, z, CoscoBlocks.Block.BARREL, null);
                    }
                }
            }
        }
    }

    private void battleBridgeFittings(SectionCanvas c, BoxRoom room, List<BridgeDeck.ConsoleCell> consoles) {
        int f = room.lowFloor();
        for (int x = room.x0() + 1; x <= room.x1() - 1; x++) {
            for (int z = room.z0() + 1; z <= room.z1() - 1; z++) {
                boolean reserved = false;
                for (BridgeDeck.ConsoleCell console : consoles) {
                    reserved |= console.cell().x() == x && console.cell().z() == z;
                }
                if (!reserved) {
                    stamp(c, x, f + 1, z, (x == -1 || x == 0) && z < room.z1() - 10 ? CoscoBlocks.Block.RED_CARPET
                            : CoscoBlocks.Block.GRAY_CARPET, null);
                }
            }
        }
        for (int x = BATTLE_SCREEN_LEFT; x <= BATTLE_SCREEN_RIGHT; x++) {
            for (int level = 1; level <= BATTLE_SCREEN_TOP; level++) {
                int y = f + level;
                int z = room.z1();
                if (c.contains(x, y, z) && c.interior(x, y, z)) {
                    c.set(x, y, z, CoscoBlocks.Block.BLACK_CONCRETE);
                }
            }
        }
    }

    // ------------------------------------------------------------------ room discovery

    void registerRooms() {
        mergeUnderSlopes();
        if (layout.shape().tuning().compactPlan()) {
            relocateAssignments();
        }
        registerSaucer();
        registerSecondary();
        registerNeck();
        registerNacelle(layout.portNacelle, CoscoShape.Region.NACELLE_PORT);
        registerNacelle(layout.starboardNacelle, CoscoShape.Region.NACELLE_STARBOARD);
        for (Map.Entry<String, CoscoRooms.Kind> entry : assigned.entrySet()) {
            if (!consumedAssignments.contains(entry.getKey())) {
                unplaced.add((names.getOrDefault(entry.getKey(), entry.getValue().title())) + " [" + entry.getKey()
                        + "]: " + unplacedWhy.getOrDefault(entry.getKey(), "the plan has no room there"));
            }
        }
        java.util.Collections.sort(unplaced);
    }

    /** Remembers why an assigned room found no site, so the account of what is missing can say so. */
    private void noteUnplaced(String key, String why) {
        if (assigned.containsKey(key)) {
            unplacedWhy.putIfAbsent(key, why);
        }
    }

    private boolean clear(BlockCell anchor) {
        return !layout.keptOut(anchor.x(), anchor.y(), anchor.z())
                && layout.standable(anchor.x(), anchor.y(), anchor.z());
    }

    /**
     * Where a room is anchored when a stairwell stands on its usual anchor: just inside the room at one
     * of the stairwell's doorways. A stairwell set into a row of rooms takes the room's corridor side,
     * doorway and all, and the room opens through the stairwell's landings instead.
     *
     * @param anchor the room's usual anchor
     * @param member the room's cells
     * @return the anchor, or null when no stairwell opens into the room there
     */
    private BlockCell besideStair(BlockCell anchor, Predicate<BlockCell> member) {
        for (Stairwell well : layout.stairwells) {
            if (!CoscoLayout.contains(well.box(), anchor.x(), anchor.y(), anchor.z())) {
                continue;
            }
            for (BlockCell threshold : well.thresholds()) {
                if (threshold.y() == anchor.y() && member.test(threshold) && clear(threshold)) {
                    return threshold;
                }
            }
        }
        return null;
    }

    /**
     * Opens the back wall between a pair of saucer room bands wherever the outer band's corridor is too
     * low to walk: on the saucer's top and bottom decks, where the hull slopes toward the rim, the outer
     * rooms join the inner ones and open onto the inner corridor instead of sealing off. The zones' ring
     * bulkhead is never opened.
     */
    private void mergeUnderSlopes() {
        SaucerPlan plan = layout.saucer;
        CoscoShape shape = layout.shape();
        List<SaucerPlan.Band> bands = plan.bands();
        for (int floor = shape.keelDeckFloor(); floor <= shape.crownDeckFloor(); floor += CoscoSpec.DECK_PITCH) {
            for (int in = 2; in + 4 < bands.size(); in++) {
                if (bands.get(in).type() != SaucerPlan.BandType.ROOMS_IN
                        || bands.get(in + 2).type() != SaucerPlan.BandType.ROOMS_OUT
                        || bands.get(in + 1).r0() == plan.zoneRadius()) {
                    continue;
                }
                SaucerPlan.Band inner = bands.get(in);
                SaucerPlan.Band outer = bands.get(in + 2);
                for (int sector = 0; sector < SaucerPlan.SECTORS; sector++) {
                    for (int half = 0; half <= 1; half++) {
                        if (plan.mergeAt(floor, in, sector, half) != null
                                || plan.mergeAt(floor, in + 2, sector, half) != null) {
                            continue;
                        }
                        boolean outerDead = false;
                        for (int slot = 0; slot < outer.slots(); slot++) {
                            double bearing = slotBearing(plan, outer, slot, sector, half);
                            outerDead |= !ringWalkable(plan, in + 4, floor, bearing, sector);
                        }
                        if (outerDead && ringWalkable(plan, in - 2, floor, slotBearing(plan, inner, 0, sector, half),
                                sector)) {
                            plan.merge(new SaucerPlan.Merge(List.of(floor), in, in + 2, sector, half));
                        }
                    }
                }
            }
        }
    }

    private static double slotBearing(SaucerPlan plan, SaucerPlan.Band band, int slot, int sector, int half) {
        double phi = plan.slotCentre(band, slot);
        return SaucerPlan.avenueBearing(sector) + (half == 1 ? phi : -phi);
    }

    private void registerSaucer() {
        SaucerPlan plan = layout.saucer;
        CoscoShape shape = layout.shape();
        Set<SaucerPlan.Merge> seenMerges = new HashSet<>();
        for (int floor = shape.keelDeckFloor(); floor <= shape.crownDeckFloor(); floor += CoscoSpec.DECK_PITCH) {
            for (SaucerPlan.Band band : plan.bands()) {
                if (!band.type().rooms()) {
                    continue;
                }
                for (int sector = 0; sector < SaucerPlan.SECTORS; sector++) {
                    for (int half = 0; half <= 1; half++) {
                        SaucerPlan.Merge merge = plan.mergeAt(floor, band.index(), sector, half);
                        int slots = merge == null ? band.slots() : 1;
                        for (int slot = 0; slot < slots; slot++) {
                            if (merge != null) {
                                if (seenMerges.contains(merge) || floor != merge.lowestFloor()
                                        || band.index() != merge.firstBand()) {
                                    continue;
                                }
                            }
                            SaucerSite site = saucerSite(band, floor, sector, half, slot, merge);
                            if (site.why() != null) {
                                noteUnplaced(key(CoscoShape.Region.SAUCER, floor, site.place()), site.why());
                                continue;
                            }
                            if (merge != null) {
                                seenMerges.add(merge);
                            }
                            registerSlot(site.slot(), band);
                        }
                    }
                }
            }
        }
    }

    /**
     * Where a saucer room stands, or why it has no place.
     *
     * @param slot the room, or null with a reason
     * @param place the room's name in the plan
     * @param why why the room is not placed, or null when it is
     */
    private record SaucerSite(Slot slot, String place, String why) {
    }

    private SaucerSite saucerSite(SaucerPlan.Band band, int floor, int sector, int half, int slot,
            SaucerPlan.Merge merge) {
        SaucerPlan plan = layout.saucer;
        CoscoShape shape = layout.shape();
        SaucerPlan.Where w = new SaucerPlan.Where();
        SaucerPlan.Band doorWall = plan.doorWallOf(band);
        boolean outward = band.type() == SaucerPlan.BandType.ROOMS_OUT;
        double anchorR = outward ? band.r1() - 1.0 : band.r0() + 1.0;
        String place = merge != null ? "m" + slotPlace(band.index(), sector, half, 0)
                : slotPlace(band.index(), sector, half, slot);
        double phi = plan.slotCentre(band, slot);
        double bearing = SaucerPlan.avenueBearing(sector) + (half == 1 ? phi : -phi);
        int[] xz = plan.cellAt(bearing, anchorR);
        BlockCell anchor = new BlockCell(xz[0], floor + 1, xz[1]);
        plan.locate(anchor.x(), anchor.y(), anchor.z(), w);
        if (w.kind != SaucerPlan.Kind.ROOM || w.sector != sector || w.half != half) {
            return new SaucerSite(null, place, "the plan has no room there");
        }
        int[] door = plan.cellAt(bearing, doorWall.mid());
        int[] outside = plan.cellAt(bearing, outward ? doorWall.r1() + 1.0 : doorWall.r0() - 1.0);
        String why = !clear(anchor) ? "its anchor " + anchor + " is kept out or cannot be stood on"
                : !layout.standable(door[0], floor + 1, door[1]) ? "its door cell cannot be stood on"
                : !layout.standable(outside[0], floor + 1, outside[1]) ? "the cell outside its door cannot be stood on"
                : !ringWalkable(plan, doorWall.index() + (outward ? 1 : -1), floor, bearing, sector)
                ? "the corridor outside its door does not reach the core"
                : shape.regionOf(anchor.x(), anchor.y(), anchor.z()) != CoscoShape.Region.SAUCER
                ? "its anchor " + anchor + " lies outside the saucer's hull" : null;
        if (why != null) {
            return new SaucerSite(null, place, why);
        }
        BlockFacing doorward = axisToward(-Math.sin(bearing) * (outward ? -1 : 1),
                -Math.cos(bearing) * (outward ? -1 : 1));
        final SaucerPlan.Merge m = merge;
        final int f = floor;
        final int b = band.index();
        final int s = sector;
        final int h = half;
        final int sl = slot;
        Predicate<BlockCell> member = cell -> {
            SaucerPlan.Where here = new SaucerPlan.Where();
            plan.locate(cell.x(), cell.y(), cell.z(), here);
            if (here.kind != SaucerPlan.Kind.ROOM || here.sector != s || here.half != h
                    || CoscoSpec.floorOf(cell.y()) != f) {
                return false;
            }
            if (m != null) {
                return plan.mergeAt(f, here.band, s, h) == m;
            }
            return here.band == b && here.slot == sl;
        };
        return new SaucerSite(new Slot(CoscoShape.Region.SAUCER, floor, anchor, doorward, member, place), place, null);
    }

    /**
     * Whether a saucer room's doorway leads somewhere: the ring corridor beyond its door wall is walkable
     * from the doorway's bearing to the sector's avenue, and the avenue from there to the core. Near the
     * rim a sloping hull can leave a stretch of ring too low to walk, and a room opening onto it would
     * be sealed off.
     *
     * @param plan the saucer's plan
     * @param corridor the index of the corridor band the door opens onto
     * @param floor the deck
     * @param bearing the doorway's bearing
     * @param sector the room's sector
     * @return true when the way from the doorway to the core is walkable
     */
    private boolean ringWalkable(SaucerPlan plan, int corridor, int floor, double bearing, int sector) {
        if (corridor < 0 || corridor >= plan.bands().size()
                || plan.bands().get(corridor).type() != SaucerPlan.BandType.CORRIDOR) {
            return false;
        }
        double r = plan.bands().get(corridor).mid();
        double avenue = SaucerPlan.avenueBearing(sector);
        double delta = bearing - avenue;
        while (delta > Math.PI) {
            delta -= 2.0 * Math.PI;
        }
        while (delta < -Math.PI) {
            delta += 2.0 * Math.PI;
        }
        int steps = (int) Math.ceil(Math.abs(delta) * r * 2.0) + 1;
        for (int i = 0; i <= steps; i++) {
            int[] xz = plan.cellAt(avenue + delta * i / steps, r);
            if (!layout.standable(xz[0], floor + 1, xz[1])) {
                return false;
            }
        }
        for (double along = r; along > plan.coreRadius(); along -= 1.0) {
            int[] xz = plan.cellAt(avenue, along);
            if (!layout.standable(xz[0], floor + 1, xz[1])) {
                return false;
            }
        }
        return true;
    }

    static BlockFacing axisToward(double dx, double dz) {
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0 ? BlockFacing.EAST : BlockFacing.WEST;
        }
        return dz >= 0 ? BlockFacing.SOUTH : BlockFacing.NORTH;
    }

    private void registerSlot(Slot slot, SaucerPlan.Band band) {
        String key = key(slot.region(), slot.floor(), slot.place());
        consumedAssignments.add(key);
        CoscoRooms.Kind kind = assigned.get(key);
        if (kind == null) {
            kind = defaultKind(slot, band);
        }
        String name = names.getOrDefault(key, kind.title());
        register(kind, name, slot.anchor(), slot.region(), slot);
    }

    private CoscoRooms.Kind defaultKind(Slot slot, SaucerPlan.Band band) {
        int deck = layout.deckNumber(slot.floor());
        int h = Math.floorMod(slot.anchor().x() * 31 + slot.anchor().z() * 17 + deck * 7, 1_000);
        CoscoRooms.Kind[] table;
        switch (slot.region()) {
            case SAUCER -> {
                boolean crown = slot.floor() >= layout.shape().crownDeckFloor() - CoscoSpec.DECK_PITCH;
                if (band != null && band.type() == SaucerPlan.BandType.RIM_ROOMS) {
                    table = new CoscoRooms.Kind[] {CoscoRooms.Kind.CREW_QUARTERS, CoscoRooms.Kind.CREW_QUARTERS,
                        CoscoRooms.Kind.OFFICER_QUARTERS, CoscoRooms.Kind.CREW_QUARTERS, CoscoRooms.Kind.LOUNGE};
                } else if (band != null && band.type() == SaucerPlan.BandType.ROOMS_OUT) {
                    table = crown ? new CoscoRooms.Kind[] {CoscoRooms.Kind.OFFICER_QUARTERS,
                        CoscoRooms.Kind.OFFICER_QUARTERS, CoscoRooms.Kind.OFFICE}
                        : new CoscoRooms.Kind[] {CoscoRooms.Kind.CREW_QUARTERS, CoscoRooms.Kind.CREW_QUARTERS,
                            CoscoRooms.Kind.STORAGE, CoscoRooms.Kind.SCIENCE_LAB, CoscoRooms.Kind.CREW_QUARTERS,
                            CoscoRooms.Kind.OFFICE};
                } else {
                    table = crown ? new CoscoRooms.Kind[] {CoscoRooms.Kind.SCIENCE_LAB, CoscoRooms.Kind.BRIEFING,
                        CoscoRooms.Kind.OFFICE}
                        : new CoscoRooms.Kind[] {CoscoRooms.Kind.SCIENCE_LAB, CoscoRooms.Kind.OFFICE,
                            CoscoRooms.Kind.SPARE_PARTS, CoscoRooms.Kind.DAMAGE_CONTROL, CoscoRooms.Kind.STORAGE,
                            CoscoRooms.Kind.GYMNASIUM, CoscoRooms.Kind.BRIEFING};
                }
            }
            case SECONDARY -> table = slot.floor() == CoscoSpec.FLOOR_PHASE
                    ? new CoscoRooms.Kind[] {CoscoRooms.Kind.KEEL_ENGINE_ROOM}
                    : slot.place().endsWith("c2") || slot.place().endsWith("c3")
                    ? new CoscoRooms.Kind[] {CoscoRooms.Kind.CREW_QUARTERS, CoscoRooms.Kind.CREW_QUARTERS,
                        CoscoRooms.Kind.OFFICER_QUARTERS}
                    : slot.floor() <= 17
                            ? new CoscoRooms.Kind[] {CoscoRooms.Kind.STORAGE, CoscoRooms.Kind.SPARE_PARTS,
                                CoscoRooms.Kind.CARGO_HOLD}
                            : new CoscoRooms.Kind[] {CoscoRooms.Kind.SPARE_PARTS, CoscoRooms.Kind.DAMAGE_CONTROL,
                                CoscoRooms.Kind.OFFICE, CoscoRooms.Kind.SCIENCE_LAB, CoscoRooms.Kind.CREW_QUARTERS,
                                CoscoRooms.Kind.STORAGE};
            case NECK -> table = new CoscoRooms.Kind[] {CoscoRooms.Kind.LOUNGE, CoscoRooms.Kind.OFFICE,
                CoscoRooms.Kind.CREW_QUARTERS, CoscoRooms.Kind.BRIEFING};
            default -> table = new CoscoRooms.Kind[] {CoscoRooms.Kind.ENGINE_ROOM, CoscoRooms.Kind.ENGINE_ROOM,
                CoscoRooms.Kind.SPARE_PARTS, CoscoRooms.Kind.ENGINE_ROOM, CoscoRooms.Kind.DAMAGE_CONTROL};
        }
        return table[h % table.length];
    }

    /**
     * Moves a secondary hull room's doorways off its middle where the hull's taper puts the middle in the
     * shell: at the bow and stern the last rooms run into the curve, and their doorways go to the
     * nearest rows a player can walk through.
     */
    private void fitDoorsToHull() {
        SecondaryPlan plan = layout.secondary;
        int x = SecondaryPlan.SPINE_HI + 1;
        for (int floor = CoscoSpec.FLOOR_PHASE; floor <= 100; floor += CoscoSpec.DECK_PITCH) {
            for (int zone = 0; zone < plan.zoneCount(); zone++) {
                for (int index = 0; index < plan.roomsIn(zone); index++) {
                    if (plan.doorsMoved(zone, index, floor)) {
                        continue;
                    }
                    int[] span = plan.roomSpan(zone, index);
                    int mid = (span[0] + span[1]) / 2;
                    if (doorwayWalkable(x, floor, mid)) {
                        continue;
                    }
                    for (int step = 1; step <= span[1] - span[0]; step++) {
                        int row = mid + (step % 2 == 1 ? -(step + 1) / 2 : step / 2);
                        if (row >= span[0] && row + 1 <= span[1] && doorwayWalkable(x, floor, row)) {
                            plan.moveDoors(zone, index, floor, floor, row);
                            break;
                        }
                    }
                }
            }
        }
    }

    /** Whether a two-wide doorway at {@code x} on rows {@code row, row + 1} has walkable space either side. */
    private boolean doorwayWalkable(int x, int floor, int row) {
        for (int z = row; z <= row + 1; z++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (!layout.standable(x + dx, floor + 1, z) || !layout.standable(-1 - x - dx, floor + 1, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    private void registerSecondary() {
        fitDoorsToHull();
        SecondaryPlan plan = layout.secondary;
        for (int floor = CoscoSpec.FLOOR_PHASE; floor <= 100; floor += CoscoSpec.DECK_PITCH) {
            for (int zone = 0; zone < plan.zoneCount(); zone++) {
                for (int index = 0; index < plan.roomsIn(zone); index++) {
                    for (int column = 0; column < 4; column++) {
                        SecondarySite site = secondarySite(floor, zone, index, column);
                        if (site.why() != null) {
                            noteUnplaced(key(CoscoShape.Region.SECONDARY, floor, secondaryPlace(zone, index, column)),
                                    site.why());
                            continue;
                        }
                        registerSlot(site.slot(), null);
                    }
                }
            }
        }
    }

    private static String secondaryPlace(int zone, int index, int column) {
        return "z" + zone + "i" + index + "c" + column;
    }

    /**
     * Where a secondary hull room stands, or why it has no place.
     *
     * @param slot the room, or null with a reason
     * @param why why the room is not placed, or null when it is
     */
    private record SecondarySite(Slot slot, String why) {
    }

    private SecondarySite secondarySite(int floor, int zone, int index, int column) {
        SecondaryPlan plan = layout.secondary;
        SecondaryPlan.Where w = new SecondaryPlan.Where();
        if (zone < 0 || zone >= plan.zoneCount() || index < 0 || index >= plan.roomsIn(zone)) {
            return new SecondarySite(null, "frame " + (zone + 1) + " has no room " + index);
        }
        int[] span = plan.roomSpan(zone, index);
        int mid = (span[0] + span[1]) / 2;
        boolean port = (column & 1) == 1;
        boolean outer = column >= 2;
        int x = outer ? (port ? SecondaryPlan.SIDE_OUTER + 2 : -SecondaryPlan.SIDE_OUTER - 3)
                : (port ? SecondaryPlan.SPINE_HI + 2 : SecondaryPlan.SPINE_LO - 2);
        BlockCell anchor = new BlockCell(x, floor + 1, mid);
        if (layout.shape().regionOf(x, floor + 1, mid) != CoscoShape.Region.SECONDARY) {
            return new SecondarySite(null, "its anchor " + anchor + " lies outside the secondary hull");
        }
        plan.locate(anchor.x(), anchor.y(), anchor.z(), w);
        if (w.kind != SecondaryPlan.Kind.ROOM || w.column != column || w.roomIndex != index) {
            return new SecondarySite(null, "its anchor " + anchor + " is not inside that room of the plan");
        }
        int doorX = port ? x - 1 : x + 1;
        int corridorX = port ? x - 2 : x + 2;
        int doorZ = plan.doorRowOf(zone, index, floor);
        final int f = floor;
        final int z0 = zone;
        final int i0 = index;
        final int c0 = column;
        Predicate<BlockCell> member = cell -> {
            if (CoscoSpec.floorOf(cell.y()) != f
                    || layout.shape().planRegionOf(cell.x(), cell.y(), cell.z()) != CoscoShape.Region.SECONDARY) {
                return false;
            }
            SecondaryPlan.Where here = new SecondaryPlan.Where();
            plan.locate(cell.x(), cell.y(), cell.z(), here);
            return here.kind == SecondaryPlan.Kind.ROOM && here.zone == z0 && here.roomIndex == i0
                    && here.column == c0;
        };
        BlockCell at = clear(anchor) ? anchor : besideStair(anchor, member);
        BlockCell byDoor = new BlockCell(x, floor + 1, doorZ);
        if (at == null && member.test(byDoor) && clear(byDoor)) {
            // The room's middle is in the hull's curve: anchor it by its doorway.
            at = byDoor;
        }
        if (at == null) {
            return new SecondarySite(null, "its anchor " + anchor + " and its doorway cannot be stood on");
        }
        boolean throughStair = at != anchor && at != byDoor;
        if (!throughStair && (!layout.standable(doorX, floor + 1, doorZ)
                || !layout.standable(corridorX, floor + 1, doorZ))) {
            return new SecondarySite(null, "its doorway or the corridor beyond it cannot be stood on");
        }
        BlockFacing doorward = port ? BlockFacing.WEST : BlockFacing.EAST;
        return new SecondarySite(new Slot(CoscoShape.Region.SECONDARY, floor, at, doorward, member,
                secondaryPlace(zone, index, column)), null);
    }

    private void registerNeck() {
        NeckPlan plan = layout.neck;
        CoscoShape.Neck n = plan.neck();
        for (int floor = CoscoSpec.floorOf((int) n.bottomY()); floor <= n.topY(); floor += CoscoSpec.DECK_PITCH) {
            double centre = n.centreZAt(floor + 2.5);
            double half = n.chordAt(floor + 2.5) / 2.0;
            int first = plan.roomIndex((int) Math.floor(centre - half));
            int last = plan.roomIndex((int) Math.ceil(centre + half));
            for (int index = first; index <= last; index++) {
                int z = index * NeckPlan.ROOM_PITCH + Math.floorMod((int) Math.round(n.topZ()), NeckPlan.ROOM_PITCH)
                        + NeckPlan.ROOM_PITCH / 2;
                for (boolean port : new boolean[] {true, false}) {
                    int x = port ? 3 : -4;
                    BlockCell anchor = new BlockCell(x, floor + 1, z);
                    if (layout.shape().regionOf(x, floor + 1, z) != CoscoShape.Region.NECK
                            || plan.locate(x, floor + 1, z) != NeckPlan.Kind.ROOM) {
                        continue;
                    }
                    final int f = floor;
                    final int i0 = index;
                    final boolean p0 = port;
                    Predicate<BlockCell> member = cell -> CoscoSpec.floorOf(cell.y()) == f
                            && layout.shape().planRegionOf(cell.x(), cell.y(), cell.z()) == CoscoShape.Region.NECK
                            && plan.locate(cell.x(), cell.y(), cell.z()) == NeckPlan.Kind.ROOM
                            && plan.roomIndex(cell.z()) == i0 && (cell.x() >= 0) == p0;
                    BlockCell at = clear(anchor) ? anchor : besideStair(anchor, member);
                    if (at == null || at == anchor && (!layout.standable(port ? 2 : -3, floor + 1, z)
                            || !layout.standable(port ? 1 : -2, floor + 1, z))) {
                        continue;
                    }
                    registerSlot(new Slot(CoscoShape.Region.NECK, floor, at,
                            port ? BlockFacing.WEST : BlockFacing.EAST, member, "i" + index + (port ? "p" : "s")),
                            null);
                }
            }
        }
    }

    private void registerNacelle(NacellePlan plan, CoscoShape.Region region) {
        CoscoShape.Capsule capsule = plan.capsule();
        int low = CoscoSpec.floorOf((int) Math.floor(capsule.cy() - capsule.radius()));
        NacellePlan.Where w = new NacellePlan.Where();
        for (int floor = low; floor <= capsule.cy() + capsule.radius(); floor += CoscoSpec.DECK_PITCH) {
            for (int zone = 0; zone < 3; zone++) {
                for (int index = 0; index < plan.roomsIn(zone); index++) {
                    int[] span = plan.roomSpan(zone, index);
                    int[] pylon = plan.pylonCross();
                    List<int[]> parts = new ArrayList<>();
                    if (pylon[0] > span[0] && pylon[1] < span[1]) {
                        parts.add(new int[] {span[0], pylon[0] - 1});
                        parts.add(new int[] {pylon[1] + 1, span[1]});
                    } else {
                        parts.add(span);
                    }
                    for (int[] part : parts) {
                        int mid = (part[0] + part[1]) / 2;
                        for (boolean outboard : new boolean[] {true, false}) {
                            int localX = outboard ? plan.axis() + 3 : plan.axis() - 4;
                            int x = plan.hullX(localX);
                            BlockCell anchor = new BlockCell(x, floor + 1, mid);
                            if (layout.shape().regionOf(x, floor + 1, mid) != region) {
                                continue;
                            }
                            plan.locate(x, floor + 1, mid, w);
                            if (w.kind != NacellePlan.Kind.ROOM) {
                                continue;
                            }
                            int doorX = plan.hullX(outboard ? localX - 1 : localX + 1);
                            int spineX = plan.hullX(outboard ? localX - 2 : localX + 2);
                            final int f = floor;
                            final int lo = part[0];
                            final int hi = part[1];
                            final boolean ob = outboard;
                            Predicate<BlockCell> member = cell -> {
                                if (CoscoSpec.floorOf(cell.y()) != f || cell.z() < lo || cell.z() > hi
                                        || layout.shape().planRegionOf(cell.x(), cell.y(), cell.z()) != region) {
                                    return false;
                                }
                                NacellePlan.Where here = new NacellePlan.Where();
                                plan.locate(cell.x(), cell.y(), cell.z(), here);
                                return here.kind == NacellePlan.Kind.ROOM && here.outboard == ob;
                            };
                            BlockCell at = clear(anchor) ? anchor : besideStair(anchor, member);
                            if (at == null || at == anchor && (!layout.standable(doorX, floor + 1, mid)
                                    || !layout.standable(spineX, floor + 1, mid))) {
                                continue;
                            }
                            BlockFacing doorward = outboard == plan.mirrored() ? BlockFacing.EAST : BlockFacing.WEST;
                            registerSlot(new Slot(region, floor, at, doorward, member,
                                    "z" + zone + "i" + index + "p" + lo + (outboard ? "o" : "i")), null);
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ zones, life support, gravity

    void planZones() {
        Map<Integer, List<CoscoLayout.Room>> byZone = new TreeMap<>();
        for (CoscoLayout.Room room : layout.rooms) {
            byZone.computeIfAbsent(room.zone(), z -> new ArrayList<>()).add(room);
        }
        for (Map.Entry<Integer, List<CoscoLayout.Room>> entry : byZone.entrySet()) {
            int zone = entry.getKey();
            if (zone == 0) {
                continue;
            }
            List<CoscoLayout.Room> candidates = new ArrayList<>(entry.getValue());
            candidates.sort(Comparator.comparing(CoscoLayout.Room::id));
            List<BlockCell> lifeSupport = new ArrayList<>();
            BlockCell seed = candidates.get(0).anchor();
            CoscoLayout.Room lsRoom = null;
            for (CoscoLayout.Room room : candidates) {
                Slot slot = slotOf.get(room);
                if (slot == null || !plainKind(room.kind())) {
                    continue;
                }
                List<BlockCell> cells = null;
                for (List<BlockCell> frame : LIFE_SUPPORT_FRAMES) {
                    cells = fitCells(slot, frame);
                    if (cells != null) {
                        break;
                    }
                }
                if (cells != null) {
                    lsRoom = retitle(room, CoscoRooms.Kind.LIFE_SUPPORT, "Life Support, " + CoscoZones.nameOf(zone));
                    lifeSupport.add(cells.get(0));
                    lifeSupport.add(cells.get(1));
                    reserve(CoscoLayout.ReservationKind.LIFE_SUPPORT, "Life support unit A", cells.get(0), null, null,
                            CoscoZones.nameOf(zone));
                    reserve(CoscoLayout.ReservationKind.LIFE_SUPPORT, "Life support unit B", cells.get(1), null, null,
                            CoscoZones.nameOf(zone));
                    reserve(CoscoLayout.ReservationKind.GRAVITY_GENERATOR, "Gravity generator, bus A", cells.get(2),
                            null, null, "A");
                    break;
                }
            }
            // Where no room can take the units, they stand against a wall of open floor near a room or
            // a stairwell landing of the zone: the core, whose rooms are all the bridge's, is one.
            List<BlockCell> seeds = new ArrayList<>();
            candidates.forEach(room -> seeds.add(room.anchor()));
            for (Stairwell well : layout.stairwells) {
                for (BlockCell landing : well.landings()) {
                    if (layout.zoneOf(landing.x(), landing.y(), landing.z()) == zone) {
                        seeds.add(landing);
                    }
                }
            }
            boolean housed = false;
            if (lsRoom == null && layout.shape().tuning().compactPlan()) {
                // A short frame given over to one hall stands its units along the hall's floor, in the air of the
                // zone's one great room; the decks under the hall are no seed for them.
                List<BlockCell> inHall = hallReservations(zone);
                if (!inHall.isEmpty()) {
                    lifeSupport.addAll(inHall);
                    housed = true;
                }
                for (CoscoLayout.Room room : candidates) {
                    for (int dy : new int[] {-5, 5, -10, 10}) {
                        seeds.add(room.anchor().offset(0, dy, 0));
                    }
                }
            }
            if (lsRoom == null && !housed) {
                for (BlockCell at : seeds) {
                    List<BlockCell> found = openFloorReservations(zone, at);
                    if (!found.isEmpty()) {
                        lifeSupport.addAll(found);
                        break;
                    }
                }
            }
            boolean bus = false;
            for (CoscoLayout.Room room : candidates) {
                Slot slot = slotOf.get(room);
                if (slot == null || !plainKind(room.kind()) || room.equals(lsRoom)) {
                    continue;
                }
                List<BlockCell> cells = fitCells(slot, List.of(new BlockCell(-3, 0, 0)));
                if (cells != null) {
                    retitle(room, CoscoRooms.Kind.SYSTEMS, "Environmental Systems, " + CoscoZones.nameOf(zone));
                    reserve(CoscoLayout.ReservationKind.GRAVITY_GENERATOR, "Gravity generator, bus B", cells.get(0),
                            null, null, "B");
                    bus = true;
                    break;
                }
            }
            for (int i = 0; !bus && i < seeds.size(); i++) {
                BlockCell cell = openFloorCell(zone, seeds.get(i), 6);
                if (cell != null) {
                    reserve(CoscoLayout.ReservationKind.GRAVITY_GENERATOR, "Gravity generator, bus B", cell, null, null,
                            "B");
                    bus = true;
                }
            }
            for (int nth = 5; !bus && layout.shape().tuning().compactPlan() && nth >= 1; nth--) {
                // A zone one small room wide has fewer clear cells against a wall than the sixth the search above
                // takes: the nearest clear one will do.
                for (int i = 0; !bus && i < seeds.size(); i++) {
                    BlockCell cell = openFloorCell(zone, seeds.get(i), nth);
                    if (cell != null) {
                        reserve(CoscoLayout.ReservationKind.GRAVITY_GENERATOR, "Gravity generator, bus B", cell, null,
                                null, "B");
                        bus = true;
                    }
                }
            }
            if (!bus) {
                layout.notes.add("zone " + zone + " (" + CoscoZones.nameOf(zone) + ") has no bus B gravity generator:"
                        + " no clear floor cell against a wall within its rooms");
            }
            Set<Integer> decks = new TreeSet<>();
            candidates.forEach(room -> decks.add(CoscoSpec.floorOf(room.anchor().y())));
            lifeSupport.forEach(cell -> decks.add(CoscoSpec.floorOf(cell.y())));
            planVentilation(zone, seeds, decks);
            layout.zoneList.add(new CoscoLayout.Zone(zone, CoscoZones.nameOf(zone), seed, List.copyOf(lifeSupport)));
        }
        // Shield generator rooms get their generators, torpedo rooms their magazines.
        for (CoscoLayout.Room room : new ArrayList<>(layout.rooms)) {
            Slot slot = slotOf.get(room);
            if (slot == null) {
                continue;
            }
            if (room.kind() == CoscoRooms.Kind.SHIELD_GENERATOR) {
                List<BlockCell> first = List.of(new BlockCell(-3, 0, -1), new BlockCell(-3, 0, 1));
                List<BlockCell> cells = fitCells(slot, first);
                if (cells == null && layout.shape().tuning().compactPlan()) {
                    // A smaller room, or a room moved to the nearest one that fits, may not take the Cosco's
                    // pair three cells in: the same pair nearer the door, or across the room, is as good.
                    for (int in : new int[] {-2, -1, 0, 1, 2, 3}) {
                        cells = fitCells(slot, List.of(new BlockCell(in, 0, -1), new BlockCell(in, 0, 1)));
                        if (cells == null) {
                            cells = fitCells(slot, List.of(new BlockCell(in, 0, -2), new BlockCell(in, 0, 2)));
                        }
                        if (cells != null) {
                            break;
                        }
                    }
                }
                if (cells != null) {
                    for (BlockCell cell : cells) {
                        reserve(CoscoLayout.ReservationKind.SHIELD_GENERATOR, room.name(), cell, null, null,
                                room.name());
                    }
                } else {
                    layout.notes.add(room.name() + " holds no shield emitters: " + fitRefusal(slot, first));
                }
            }
            if (room.kind() == CoscoRooms.Kind.REACTOR_PLANT && !reserveBanks(room.name(), slot, SAUCER_BANKS)
                    && !(layout.shape().tuning().compactPlan() && reserveBanksAnywhere(room.name(), slot, 2))) {
                List<BlockCell> first = new ArrayList<>();
                SAUCER_BANKS.get(0).forEach(first::addAll);
                layout.notes.add(room.name() + " has no cores: none of " + SAUCER_BANKS.size()
                        + " arrangements of two banks fits its room (the first: " + fitRefusal(slot, first) + ")");
            }
        }
        planNacellePlant(CoscoZones.NACELLE_PORT, "Reactor Plant 6 (port nacelle)");
        planNacellePlant(CoscoZones.NACELLE_STARBOARD, "Reactor Plant 7 (starboard nacelle)");
        planComputerCores();
    }

    /** How far apart her two computer cores stand, in cells along the room's floor. */
    static final int COMPUTER_CORE_SPACING = 6;

    /**
     * The ship computer's cores (ADR-0136 D2), added by the Lumen computer fit-out: two racks on the floor of the
     * saucer's Computer Core room, facing its door, the first on bus A and the second on bus B. They stand
     * {@value #COMPUTER_CORE_SPACING} cells apart, so neither bus's feed passes within two cells of the other's core
     * ({@link CoscoSystems}), and never in a cell of the room's columns ({@link SaucerRoomFittings}). Any one served
     * core is the whole computer, so either bus keeps it running without the other.
     *
     * <p>Planned after every other reservation, so the ledger's order, and with it the order the buses are grown
     * in, is what it was before them.
     */
    private void planComputerCores() {
        for (CoscoLayout.Room room : layout.rooms) {
            Slot slot = slotOf.get(room);
            if (slot == null || room.kind() != CoscoRooms.Kind.COMPUTER_CORE) {
                continue;
            }
            List<BlockCell> cells = computerCoreCells(slot);
            if (cells == null) {
                layout.notes.add(room.name() + " holds no computer cores: no two clear floor cells "
                        + COMPUTER_CORE_SPACING + " apart clear of its columns");
                return;
            }
            reserve(CoscoLayout.ReservationKind.COMPUTER_CORE, "Computer core, bus A", cells.get(0), slot.doorward(),
                    null, "A");
            reserve(CoscoLayout.ReservationKind.COMPUTER_CORE, "Computer core, bus B", cells.get(1), slot.doorward(),
                    null, "B");
            return;
        }
        layout.notes.add("she has no Computer Core room to hold the ship computer's cores");
    }

    /**
     * Two floor cells for the computer's cores in the Computer Core room's frame, the nearest the door first, or
     * null when none are clear. The search starts five cells deeper than the room's anchor, so the way in stays
     * open.
     */
    private List<BlockCell> computerCoreCells(Slot slot) {
        for (int u = -3; u >= -16; u--) {
            for (int w = -8; w + COMPUTER_CORE_SPACING <= 8; w++) {
                List<BlockCell> cells = fitCells(slot,
                        List.of(new BlockCell(u, 0, w), new BlockCell(u, 0, w + COMPUTER_CORE_SPACING)));
                if (cells != null && cells.stream().noneMatch(LayoutFit::computerColumn)) {
                    return cells;
                }
            }
        }
        return null;
    }

    /** Whether a cell is one of the Computer Core room's columns, which {@link SaucerRoomFittings} stands. */
    private static boolean computerColumn(BlockCell cell) {
        return Math.floorMod(cell.x(), 4) == 1 && Math.floorMod(cell.z(), 4) == 1;
    }

    /** The label of a reactor core on her A bus; every plant has a bank on each (Issue #279). */
    static final String BANK_A = "bank A";

    /** The label of a reactor core on her B bus. */
    static final String BANK_B = "bank B";

    private static List<BlockCell> square(int u, int w) {
        return List.of(new BlockCell(u, 0, w), new BlockCell(u, 0, w + 1), new BlockCell(u - 1, 0, w),
                new BlockCell(u - 1, 0, w + 1));
    }

    /**
     * Where a saucer plant's two banks of four may stand, in its room's frame, tried in order: a bank per
     * bus, a clear row between them so they never touch.
     */
    private static final List<List<List<BlockCell>>> SAUCER_BANKS = List.of(
            List.of(square(-5, 0), square(-5, 3)),
            List.of(square(-5, -3), square(-5, 0)),
            List.of(square(-5, 0), square(-8, 0)),
            List.of(square(-4, -1), square(-4, 2)),
            List.of(square(-3, 0), square(-6, 0)));

    /** Where one bank of a nacelle plant may stand in an engine room, tried in order. */
    private static final List<List<List<BlockCell>>> NACELLE_BANK = List.of(
            List.of(square(-5, 0)), List.of(square(-4, 0)), List.of(square(-3, 0)), List.of(square(-4, -1)),
            List.of(square(-3, -1)), List.of(square(-5, -1)), List.of(square(-6, 0)));

    /**
     * Reserves a plant's banks in a room: the first arrangement that fits, the first bank on bus A and the
     * second on bus B.
     *
     * @return whether one fitted
     */
    private boolean reserveBanks(String plant, Slot slot, List<List<List<BlockCell>>> arrangements) {
        for (List<List<BlockCell>> banks : arrangements) {
            List<BlockCell> frame = new ArrayList<>();
            banks.forEach(frame::addAll);
            List<BlockCell> cells = fitCells(slot, frame);
            if (cells == null) {
                continue;
            }
            int i = 0;
            for (int bank = 0; bank < banks.size(); bank++) {
                for (int k = 0; k < banks.get(bank).size(); k++) {
                    reserve(CoscoLayout.ReservationKind.REACTOR_CORE, bank == 0 ? BANK_A : BANK_B, cells.get(i++),
                            null, null, plant);
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Reserves a plant's banks wherever a room has the floor: for a compact hull, whose rooms are shallower than
     * the fixed arrangements reach. Each bank is a square of four cores and the banks keep a clear row between
     * them, so two buses' banks never touch; the first found is bus A's, the second bus B's. The search starts
     * where the room's frame begins two cells in from its doorway, so the doorway's own lane stays clear.
     *
     * @return whether the room holds that many banks
     */
    private boolean reserveBanksAnywhere(String plant, Slot slot, int banks) {
        List<List<BlockCell>> found = new ArrayList<>();
        for (int u = 0; u >= -14 && found.size() < banks; u--) {
            for (int w = -8; w <= 8 && found.size() < banks; w++) {
                List<BlockCell> cells = fitBank(slot, square(u, w));
                if (cells == null || touchesAny(cells, found)) {
                    continue;
                }
                found.add(cells);
            }
        }
        if (found.size() < banks) {
            return false;
        }
        for (int bank = 0; bank < banks; bank++) {
            for (BlockCell cell : found.get(bank)) {
                reserve(CoscoLayout.ReservationKind.REACTOR_CORE, bank == 0 ? BANK_A : BANK_B, cell, null, null, plant);
            }
        }
        return true;
    }

    /**
     * A reactor bank's cells in a room, as {@link #fitCells} gives them; on a compact hull also none within two
     * cells of a life-support unit or a gravity generator, whose feed would otherwise take the bank's bus.
     */
    private List<BlockCell> fitBank(Slot slot, List<BlockCell> frame) {
        List<BlockCell> cells = fitCells(slot, frame);
        if (cells == null || !layout.shape().tuning().compactPlan()) {
            return cells;
        }
        for (CoscoLayout.Reservation r : layout.ledger.all()) {
            if (r.kind() != CoscoLayout.ReservationKind.LIFE_SUPPORT
                    && r.kind() != CoscoLayout.ReservationKind.GRAVITY_GENERATOR) {
                continue;
            }
            for (BlockCell cell : cells) {
                if (Math.abs(cell.x() - r.cell().x()) <= 2 && Math.abs(cell.y() - r.cell().y()) <= 2
                        && Math.abs(cell.z() - r.cell().z()) <= 2) {
                    return null;
                }
            }
        }
        return cells;
    }

    /** Whether any cell is within one cell, diagonals included, of a cell of another bank. */
    private static boolean touchesAny(List<BlockCell> cells, List<List<BlockCell>> others) {
        for (List<BlockCell> other : others) {
            for (BlockCell a : cells) {
                for (BlockCell b : other) {
                    if (Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.y() - b.y()) <= 1 && Math.abs(a.z() - b.z()) <= 1) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * A nacelle's plant (Issue #279): a bank of four capital cores in a warp-coil engine room at each end,
     * bus A's aft and bus B's forward. Each end of a nacelle is a pressure zone beyond her pylon's, so a
     * lost pylon zone leaves each end its own generation.
     */
    private void planNacellePlant(int nacelle, String plant) {
        String[] ends = {"aft", "forward"};
        for (int end = 0; end < 2; end++) {
            int zone = nacelle + (end == 0 ? 0 : 2);
            List<CoscoLayout.Room> rooms = new ArrayList<>();
            for (CoscoLayout.Room room : layout.rooms) {
                if (room.zone() == zone && room.kind() == CoscoRooms.Kind.ENGINE_ROOM && slotOf.containsKey(room)) {
                    rooms.add(room);
                }
            }
            rooms.sort(Comparator.comparing(CoscoLayout.Room::id));
            boolean placed = false;
            for (CoscoLayout.Room room : rooms) {
                Slot slot = slotOf.get(room);
                List<BlockCell> cells = null;
                for (List<List<BlockCell>> bank : NACELLE_BANK) {
                    cells = fitBank(slot, bank.get(0));
                    if (cells != null) {
                        break;
                    }
                }
                if (cells == null && layout.shape().tuning().compactPlan()) {
                    for (int u = 0; u >= -14 && cells == null; u--) {
                        for (int w = -8; w <= 8 && cells == null; w++) {
                            cells = fitBank(slot, square(u, w));
                        }
                    }
                }
                if (cells == null) {
                    continue;
                }
                placed = true;
                retitle(room, CoscoRooms.Kind.REACTOR_PLANT, plant.replace(")", ", " + ends[end] + " bank)"));
                for (BlockCell cell : cells) {
                    reserve(CoscoLayout.ReservationKind.REACTOR_CORE, end == 0 ? BANK_A : BANK_B, cell, null, null,
                            plant);
                }
                break;
            }
            if (!placed) {
                String first = rooms.isEmpty() ? "it has no engine room"
                        : "the first: " + fitRefusal(slotOf.get(rooms.get(0)), square(-5, 0)) + ", room "
                                + rooms.get(0).id() + " anchored at " + slotOf.get(rooms.get(0)).anchor();
                layout.notes.add(plant + " has no " + ends[end] + " bank: none of " + rooms.size()
                        + " engine rooms in its " + ends[end] + " zone takes four cores (" + first + ")");
            }
        }
    }

    private static boolean plainKind(CoscoRooms.Kind kind) {
        return switch (kind) {
            case CREW_QUARTERS, OFFICE, STORAGE, SPARE_PARTS, SCIENCE_LAB, BRIEFING, GYMNASIUM, LOUNGE, ENGINE_ROOM,
                    DAMAGE_CONTROL, OFFICER_QUARTERS, CARGO_HOLD, KEEL_ENGINE_ROOM -> true;
            default -> false;
        };
    }

    private CoscoLayout.Room retitle(CoscoLayout.Room room, CoscoRooms.Kind kind, String name) {
        int index = layout.rooms.indexOf(room);
        CoscoLayout.Room renamed = new CoscoLayout.Room(room.id(), kind, name, room.deck(), room.zone(), room.anchor(),
                room.region());
        layout.rooms.set(index, renamed);
        Slot slot = slotOf.remove(room);
        if (slot != null) {
            slotOf.put(renamed, slot);
        }
        return renamed;
    }

    /**
     * Cells of a room in its own frame ({@code +X} toward its door, origin two cells in from the door),
     * or null when any is not clear floor inside the room.
     */
    List<BlockCell> fitCells(Slot slot, List<BlockCell> frame) {
        BlockCell origin = originOf(slot);
        List<BlockCell> cells = new ArrayList<>();
        for (BlockCell local : frame) {
            BlockCell cell = placed(origin, local, slot.doorward());
            if (!slot.member().test(cell) || !layout.interiorAt(cell.x(), cell.y(), cell.z())
                    || !layout.interiorAt(cell.x(), cell.y() + 1, cell.z()) || reservedInterior.contains(cell)
                    || layout.keptOut(cell.x(), cell.y(), cell.z())
                    || layout.onZoneBand(cell.x(), cell.y(), cell.z()) || nearBand(cell)) {
                return null;
            }
            cells.add(cell);
        }
        return cells;
    }

    /** Why a frame does not fit a room, naming the first cell that is refused and the reason, or null if it fits. */
    String fitRefusal(Slot slot, List<BlockCell> frame) {
        BlockCell origin = originOf(slot);
        for (BlockCell local : frame) {
            BlockCell cell = placed(origin, local, slot.doorward());
            String why = !slot.member().test(cell) ? "outside the room"
                    : !layout.interiorAt(cell.x(), cell.y(), cell.z())
                            || !layout.interiorAt(cell.x(), cell.y() + 1, cell.z()) ? "not in the hull's air"
                    : reservedInterior.contains(cell) ? "already reserved"
                    : layout.keptOut(cell.x(), cell.y(), cell.z()) ? "kept out by a stairwell or room"
                    : layout.onZoneBand(cell.x(), cell.y(), cell.z()) ? "on a zone bulkhead" : null;
            if (why != null) {
                return cell + " is " + why;
            }
        }
        return null;
    }

    static BlockCell originOf(Slot slot) {
        BlockFacing d = slot.doorward();
        return slot.anchor().offset(-2 * d.stepX(), 0, -2 * d.stepZ());
    }

    static BlockCell placed(BlockCell origin, BlockCell local, BlockFacing forward) {
        BlockCell turned = switch (forward) {
            case EAST -> local;
            case SOUTH -> new BlockCell(-local.z(), local.y(), local.x());
            case WEST -> new BlockCell(-local.x(), local.y(), -local.z());
            case NORTH -> new BlockCell(local.z(), local.y(), -local.x());
            default -> throw new IllegalArgumentException("not horizontal: " + forward);
        };
        return origin.offset(turned.x(), turned.y(), turned.z());
    }

    /**
     * A zone's ventilation trunks: columns of vents through the deck floors, in corridors beside its rooms
     * and landings, until every deck the zone has a room or a life-support unit on shares one body of
     * air. Each trunk is the candidate column that joins the most decks not yet joined to the first; a
     * zone whose decks a stairwell already joins still gets one, which costs a block a deck.
     */
    private void planVentilation(int zone, List<BlockCell> seeds, Set<Integer> decks) {
        Set<Integer> joined = new TreeSet<>();
        for (int trunk = 0; trunk < 4; trunk++) {
            VentColumn column = bestTrunk(zone, seeds, decks, joined);
            if (column == null) {
                return;
            }
            layout.features.add(column);
            List<Integer> floors = column.floors();
            for (int floor = floors.get(0) - CoscoSpec.DECK_PITCH; floor <= floors.get(floors.size() - 1);
                    floor += CoscoSpec.DECK_PITCH) {
                joined.add(floor);
            }
            if (joined.containsAll(decks)) {
                return;
            }
        }
    }

    /** The trunk that joins the most of a zone's decks that the trunks so far have not, touching them. */
    private VentColumn bestTrunk(int zone, List<BlockCell> seeds, Set<Integer> decks, Set<Integer> joined) {
        Set<Long> tried = new HashSet<>();
        List<Integer> best = List.of();
        int bestScore = 0;
        int bestX = 0;
        int bestZ = 0;
        BlockFacing[] around = {BlockFacing.EAST, BlockFacing.WEST, BlockFacing.NORTH, BlockFacing.SOUTH};
        for (BlockCell seed : seeds) {
            for (BlockFacing f : around) {
                for (int step = 1; step <= 14; step++) {
                    int x = seed.x() + f.stepX() * step;
                    int z = seed.z() + f.stepZ() * step;
                    if (!layout.passage(x, seed.y(), z) || layout.channelAt(x, seed.y() - 1, z)) {
                        continue;
                    }
                    if (tried.add(((long) x << 32) ^ (z & 0xffffffffL))) {
                        List<Integer> run = ventRun(zone, x, z);
                        int score = trunkScore(run, decks, joined);
                        if (score > bestScore || (score == bestScore && score > 0 && run.size() > best.size())) {
                            best = run;
                            bestScore = score;
                            bestX = x;
                            bestZ = z;
                        }
                    }
                    break;
                }
            }
        }
        return bestScore == 0 ? null : new VentColumn(bestX, bestZ, best);
    }

    /**
     * How many decks a trunk newly joins: the zone's decks it reaches that are not joined yet, provided
     * it also reaches one that is (the first trunk joins whatever it reaches).
     */
    private static int trunkScore(List<Integer> run, Set<Integer> decks, Set<Integer> joined) {
        if (run.isEmpty()) {
            return 0;
        }
        int lowest = run.get(0) - CoscoSpec.DECK_PITCH;
        int highest = run.get(run.size() - 1);
        int fresh = 0;
        boolean touches = joined.isEmpty();
        for (int deck : decks) {
            if (deck >= lowest && deck <= highest) {
                if (joined.contains(deck)) {
                    touches = true;
                } else {
                    fresh++;
                }
            }
        }
        return touches ? fresh : 0;
    }

    /** The longest run of floors a zone's trunk at a column can vent: corridor above and below, in the zone. */
    private List<Integer> ventRun(int zone, int x, int z) {
        List<Integer> longest = new ArrayList<>();
        List<Integer> run = new ArrayList<>();
        for (int floor = CoscoSpec.FLOOR_PHASE + CoscoSpec.DECK_PITCH; floor <= layout.shape().bridgeFloor();
                floor += CoscoSpec.DECK_PITCH) {
            boolean ok = layout.zoneOf(x, floor + 1, z) == zone && layout.zoneOf(x, floor - 1, z) == zone
                    && layout.standable(x, floor + 1, z) && layout.interiorAt(x, floor - 1, z)
                    && layout.passage(x, floor + 1, z) && layout.passage(x, floor - 1, z)
                    && !layout.keptOut(x, floor + 1, z) && !layout.keptOut(x, floor - 1, z)
                    && !layout.onZoneBand(x, floor + 1, z) && !layout.onZoneBand(x, floor - 1, z)
                    && !layout.channelAt(x, floor, z) && !reservedInterior.contains(new BlockCell(x, floor + 1, z));
            if (ok) {
                run.add(floor);
                if (run.size() > longest.size()) {
                    longest = new ArrayList<>(run);
                }
            } else {
                run.clear();
            }
        }
        return longest;
    }

    /**
     * Where a zone's two life-support units and its bus A gravity generator stand in a room, in the
     * room's frame: unit A, unit B, the generator. Unit B stands at least four cells from the other two,
     * so the feeds of bus A and bus B that reach them never have to pass within two cells of the other
     * bus's load (Issue #279, {@link CoscoSystems}).
     */
    private static final List<List<BlockCell>> LIFE_SUPPORT_FRAMES = List.of(
            List.of(new BlockCell(-3, 0, -1), new BlockCell(-5, 0, 2), new BlockCell(-3, 0, -2)),
            List.of(new BlockCell(-3, 0, -2), new BlockCell(-3, 0, 2), new BlockCell(-3, 0, -3)),
            List.of(new BlockCell(-3, 0, -1), new BlockCell(-3, 0, 3), new BlockCell(-3, 0, -2)),
            List.of(new BlockCell(-2, 0, -1), new BlockCell(-5, 0, 1), new BlockCell(-2, 0, -2)),
            List.of(new BlockCell(-4, 0, -1), new BlockCell(-4, 0, 3), new BlockCell(-4, 0, -2)),
            List.of(new BlockCell(-3, 0, 1), new BlockCell(-5, 0, -2), new BlockCell(-3, 0, 2)));

    /**
     * Both life-support units and the bus A gravity generator on open floor near a seed, or nothing; unit
     * B at least four cells from the other two, for the reason {@link #LIFE_SUPPORT_FRAMES} gives.
     */
    private List<BlockCell> openFloorReservations(int zone, BlockCell seed) {
        BlockCell a = openFloorCell(zone, seed, 3);
        BlockCell g = openFloorCell(zone, seed, 4);
        BlockCell b = null;
        for (int nth = 5; nth <= 60 && a != null && g != null; nth++) {
            BlockCell candidate = openFloorCell(zone, seed, nth);
            if (candidate == null) {
                break;
            }
            if (manhattan(candidate, a) >= 4 && manhattan(candidate, g) >= 4) {
                b = candidate;
                break;
            }
        }
        if (a == null || b == null || g == null) {
            return List.of();
        }
        String zoneName = CoscoZones.nameOf(zone);
        reserve(CoscoLayout.ReservationKind.LIFE_SUPPORT, "Life support unit A", a, null, null, zoneName);
        reserve(CoscoLayout.ReservationKind.LIFE_SUPPORT, "Life support unit B", b, null, null, zoneName);
        reserve(CoscoLayout.ReservationKind.GRAVITY_GENERATOR, "Gravity generator, bus A", g, null, null, "A");
        return List.of(a, b);
    }

    /**
     * A hall's two life-support units and its bus A gravity generator on the hall's floor along its west wall,
     * clear of its doorways, or nothing; unit B at least four cells from the other two.
     */
    private List<BlockCell> hallReservations(int zone) {
        for (BoxRoom hall : layout.boxRooms) {
            if (hall.kind() != CoscoRooms.Kind.MAIN_ENGINEERING) {
                continue;
            }
            int mid = (hall.z0() + hall.z1()) / 2;
            // The hall's lowest deck lies where the hull is narrowest; the first deck whose west wall is in the hull.
            for (int y = hall.lowFloor() + 1; y <= hall.highFloor() + 1; y += CoscoSpec.DECK_PITCH) {
                if (layout.zoneOf(hall.x0() + 2, y, hall.z0() + 3) != zone) {
                    continue;
                }
                List<BlockCell> free = new ArrayList<>();
                for (int z = hall.z0() + 2; z <= hall.z1() - 2; z++) {
                    // Not across the doorways in the hall's west wall, at the middle of the hall six either side.
                    if (Math.abs(z - (mid - 6)) <= 1 || Math.abs(z - (mid + 6)) <= 1) {
                        continue;
                    }
                    BlockCell cell = new BlockCell(hall.x0() + 2, y, z);
                    if (layout.interiorAt(cell.x(), y, cell.z()) && layout.interiorAt(cell.x(), y + 1, cell.z())
                            && layout.zoneOf(cell.x(), y, cell.z()) == zone && !reservedInterior.contains(cell)
                            && !layout.onZoneBand(cell.x(), y, cell.z())) {
                        free.add(cell);
                    }
                }
                for (int i = 0; i + 1 < free.size(); i++) {
                    BlockCell a = free.get(i);
                    BlockCell g = free.get(i + 1);
                    for (int j = free.size() - 1; j > i + 1; j--) {
                        BlockCell b = free.get(j);
                        if (manhattan(a, b) >= 4 && manhattan(g, b) >= 4) {
                            String zoneName = CoscoZones.nameOf(zone);
                            reserve(CoscoLayout.ReservationKind.LIFE_SUPPORT, "Life support unit A", a, null, null,
                                    zoneName);
                            reserve(CoscoLayout.ReservationKind.LIFE_SUPPORT, "Life support unit B", b, null, null,
                                    zoneName);
                            reserve(CoscoLayout.ReservationKind.GRAVITY_GENERATOR, "Gravity generator, bus A", g, null,
                                    null, "A");
                            return List.of(a, b);
                        }
                    }
                }
            }
        }
        return List.of();
    }

    private static int manhattan(BlockCell p, BlockCell q) {
        return Math.abs(p.x() - q.x()) + Math.abs(p.y() - q.y()) + Math.abs(p.z() - q.z());
    }

    /** A clear floor cell of a zone against a wall, found by walking out from a seed. */
    private BlockCell openFloorCell(int zone, BlockCell seed, int nth) {
        int found = 0;
        for (int radius = 2; radius <= 14; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    BlockCell cell = seed.offset(dx, 0, dz);
                    if (reservedInterior.contains(cell)
                            || (layout.shape().tuning().compactPlan() && anchorCells().contains(cell))
                            || nearBand(cell)
                            || layout.keptOut(cell.x(), cell.y(), cell.z())
                            || layout.passage(cell.x(), cell.y(), cell.z())
                            || !layout.standable(cell.x(), cell.y(), cell.z())
                            || layout.zoneOf(cell.x(), cell.y(), cell.z()) != zone
                            || layout.onZoneBand(cell.x(), cell.y(), cell.z())
                            || !againstWall(cell)) {
                        continue;
                    }
                    if (++found >= nth) {
                        return cell;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Whether a compact hull's unit would stand against a zone bulkhead: within two cells of the band, on its deck or
     * the one under it. A unit there shuts in the door cut through the bulkhead below it, whose lintel no conduit
     * can then reach.
     */
    private boolean nearBand(BlockCell cell) {
        if (!layout.shape().tuning().compactPlan()) {
            return false;
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -1; dy <= 0; dy++) {
                    if (layout.onZoneBand(cell.x() + dx, cell.y() + dy, cell.z() + dz)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private Set<BlockCell> anchorCells;

    /** The cells rooms are anchored on: a player must be able to stand on each, so no unit may take one. */
    private Set<BlockCell> anchorCells() {
        if (anchorCells == null) {
            anchorCells = new HashSet<>();
            layout.rooms.forEach(room -> anchorCells.add(room.anchor()));
        }
        return anchorCells;
    }

    private boolean againstWall(BlockCell cell) {
        for (BlockFacing f : new BlockFacing[] {BlockFacing.EAST, BlockFacing.WEST, BlockFacing.NORTH,
            BlockFacing.SOUTH}) {
            BlockCell n = cell.offset(f.stepX(), 0, f.stepZ());
            if (!layout.interiorAt(n.x(), n.y(), n.z())) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ turbolift banks

    void planLiftBanks() {
        CoscoShape shape = layout.shape();
        int czi = layout.czi;
        // The saucer's core: a forward and an aft bank on every saucer deck, the aft one up to the bridge.
        List<CoscoLayout.Reservation> fore = new ArrayList<>();
        List<CoscoLayout.Reservation> aft = new ArrayList<>();
        for (int floor = shape.bridgeFloor(); floor >= shape.keelDeckFloor(); floor -= CoscoSpec.DECK_PITCH) {
            if (floor < shape.bridgeFloor()) {
                pads(fore, "Saucer core forward", floor, new int[][] {{-4, czi + 9}, {3, czi + 9}});
            }
            pads(aft, "Saucer core aft", floor, new int[][] {{-4, czi - 9}, {3, czi - 9}});
        }
        bank("Saucer core forward", fore);
        bank("Saucer core aft", aft);
        // The saucer's four quarter banks, on the diagonal avenues where they cross the middle ring.
        SaucerPlan plan = layout.saucer;
        List<SaucerPlan.Band> corridors = plan.bands().stream()
                .filter(b -> b.type() == SaucerPlan.BandType.CORRIDOR).toList();
        if (corridors.size() >= 2) {
            SaucerPlan.Band ring = corridors.get(corridors.size() / 2);
            for (int sector : new int[] {1, 3, 5, 7}) {
                List<CoscoLayout.Reservation> pads = new ArrayList<>();
                String name = "Saucer " + CoscoZones.nameOf(CoscoZones.SAUCER_INNER + sector).replace("saucer inner ",
                        "") + " quarter";
                for (int floor = shape.crownDeckFloor(); floor >= shape.keelDeckFloor();
                        floor -= CoscoSpec.DECK_PITCH) {
                    double bearing = SaucerPlan.avenueBearing(sector);
                    int[] a = plan.cellAt(bearing + 3.0 / ring.mid(), ring.r1() - 0.5);
                    int[] b = plan.cellAt(bearing - 3.0 / ring.mid(), ring.r1() - 0.5);
                    pads(pads, name, floor, new int[][] {a, b});
                }
                bank(name, pads);
            }
        }
        // The secondary hull: aft and forward banks in the cross corridors either end of engineering.
        SecondaryPlan secondary = layout.secondary;
        int eng = engineeringZone(secondary);
        for (int zone : new int[] {Math.max(1, eng - 1), Math.min(secondary.zoneCount() - 1, eng + 1)}) {
            List<CoscoLayout.Reservation> pads = new ArrayList<>();
            int[] cross = secondary.crossCorridor(zone);
            String name = zone < eng ? "Secondary hull aft" : "Secondary hull forward";
            for (int floor = 97; floor >= CoscoSpec.FLOOR_PHASE; floor -= CoscoSpec.DECK_PITCH) {
                pads(pads, name, floor, new int[][] {{SecondaryPlan.SPINE_HI + 2, cross[0] + 1},
                    {SecondaryPlan.SPINE_LO - 2, cross[0] + 1}});
            }
            bank(name, pads);
        }
        // The keel: a short bank beside the keel stair, down to the keel deck the hull's banks cannot reach.
        int keelDeckFloor = Integer.MIN_VALUE;
        for (Stairwell well : layout.stairwells) {
            if (!well.name().equals("Keel stair")) {
                continue;
            }
            List<CoscoLayout.Reservation> pads = new ArrayList<>();
            int padZ = well.z0() - 6;
            if (layout.shape().tuning().compactPlan()) {
                // The keel deck lies in a hull that rises toward its ends: the bank stands where its lowest deck
                // has head room, beside the stair, not where the Cosco's deeper keel put it.
                for (int dz : new int[] {-6, -5, -4, -3, -2, 4, 5, 6, 7, 8, 9, 10, 11, 12, -7, -8, -9, -10, -12}) {
                    if (padClear(SecondaryPlan.SPINE_HI, well.lowFloor(), well.z0() + dz)
                            && padClear(SecondaryPlan.SPINE_LO, well.lowFloor(), well.z0() + dz)) {
                        padZ = well.z0() + dz;
                        break;
                    }
                }
            }
            for (int floor = well.highFloor(); floor >= well.lowFloor(); floor -= CoscoSpec.DECK_PITCH) {
                pads(pads, "Keel", floor, new int[][] {{SecondaryPlan.SPINE_HI, padZ}, {SecondaryPlan.SPINE_LO, padZ}});
            }
            if (pads.stream().noneMatch(r -> r.cell().y() == well.lowFloor())) {
                keelDeckFloor = well.lowFloor();
            }
            bank("Keel", pads);
        }
        // The neck: a bank at each end of its connecting corridor.
        CoscoShape.Neck n = shape.neck();
        List<CoscoLayout.Reservation> neckFore = new ArrayList<>();
        List<CoscoLayout.Reservation> neckAft = new ArrayList<>();
        for (int floor = CoscoSpec.floorOf((int) Math.floor(n.topY())); floor >= CoscoSpec.FLOOR_PHASE;
                floor -= CoscoSpec.DECK_PITCH) {
            if (floor > n.topY() || floor + 5 < n.bottomY()) {
                continue;
            }
            int foreZ = layout.tower.z0() + 11;
            int aftZ = layout.tower.z0() - 6;
            pads(neckFore, "Neck forward", floor, new int[][] {{1, foreZ}, {-2, foreZ}});
            pads(neckAft, "Neck aft", floor, new int[][] {{1, aftZ}, {-2, aftZ}});
        }
        bank("Neck forward", neckFore.stream().filter(r -> layout.shape().regionOf(r.cell().x(), r.cell().y() + 1,
                r.cell().z()) == CoscoShape.Region.NECK).toList());
        bank("Neck aft", neckAft.stream().filter(r -> layout.shape().regionOf(r.cell().x(), r.cell().y() + 1,
                r.cell().z()) == CoscoShape.Region.NECK).toList());
        if (layout.shape().tuning().compactPlan()) {
            uncoveredDecks();
            int keelFloor = keelDeckFloor;
            if (keelFloor != Integer.MIN_VALUE && layout.liftBanks.stream()
                    .noneMatch(bank -> bank.pads().stream().anyMatch(pad -> pad.cell().y() == keelFloor))) {
                layout.notes.add("deck " + layout.deckNumber(keelFloor) + " (the keel) has no turbolift pad: "
                        + "beside the keel stair the hull is too shallow to stand one, and the stair serves the deck");
            }
        }
        // Each nacelle: a bank in its aft and forward zones' cross corridors.
        for (NacellePlan plan2 : List.of(layout.portNacelle, layout.starboardNacelle)) {
            String side = plan2.mirrored() ? "Starboard nacelle" : "Port nacelle";
            for (int zone : new int[] {0, 2}) {
                List<CoscoLayout.Reservation> pads = new ArrayList<>();
                int[] cross = plan2.crossCorridor(zone);
                int x1 = plan2.hullX(plan2.axis() + 2);
                int x2 = plan2.hullX(plan2.axis() - 3);
                for (int floor = 177; floor >= 97; floor -= CoscoSpec.DECK_PITCH) {
                    pads(pads, side + (zone == 0 ? " aft" : " forward"), floor,
                            new int[][] {{x1, cross[0] + 1}, {x2, cross[0] + 1}});
                }
                bank(side + (zone == 0 ? " aft" : " forward"), pads);
            }
        }
    }

    /**
     * A short secondary hull's top deck lies under the armour belts round the hall, where the cross corridors' pads
     * have no head room: a bank of its own stands wherever the hull gives a pair of pads on that deck and one beside
     * it, along the keel's spine, so no deck of the hull is left without a turbolift.
     */
    private void uncoveredDecks() {
        Set<Integer> covered = new HashSet<>();
        for (CoscoLayout.LiftBank bank : layout.liftBanks) {
            bank.pads().forEach(pad -> covered.add(pad.cell().y()));
        }
        SecondaryPlan plan = layout.secondary;
        int low = plan.stern();
        int high = (int) Math.ceil(layout.shape().secondary().cz() + layout.shape().secondary().rz());
        for (int floor = CoscoSpec.FLOOR_PHASE; floor <= 97; floor += CoscoSpec.DECK_PITCH) {
            if (covered.contains(floor) || layout.deckNumber(floor) < 1) {
                continue;
            }
            boolean hasSecondaryAir = false;
            for (int z = low; z <= high && !hasSecondaryAir; z++) {
                hasSecondaryAir = padClear(SecondaryPlan.SPINE_HI + 2, floor, z);
            }
            if (!hasSecondaryAir) {
                continue;
            }
            for (int z = low; z <= high; z++) {
                for (int partner : new int[] {floor - CoscoSpec.DECK_PITCH, floor + CoscoSpec.DECK_PITCH}) {
                    if (padClear(SecondaryPlan.SPINE_HI + 2, floor, z) && padClear(SecondaryPlan.SPINE_LO - 2, floor, z)
                            && padClear(SecondaryPlan.SPINE_HI + 2, partner, z)
                            && padClear(SecondaryPlan.SPINE_LO - 2, partner, z)) {
                        List<CoscoLayout.Reservation> pads = new ArrayList<>();
                        if (bandNear(SecondaryPlan.SPINE_HI + 2, floor, z)
                                || bandNear(SecondaryPlan.SPINE_LO - 2, floor, z)) {
                            continue;
                        }
                        for (int f : new int[] {Math.max(floor, partner), Math.min(floor, partner)}) {
                            pads(pads, "Secondary hull amidships", f, new int[][] {{SecondaryPlan.SPINE_HI + 2, z},
                                {SecondaryPlan.SPINE_LO - 2, z}});
                        }
                        bank("Secondary hull amidships", pads);
                        covered.add(floor);
                        covered.add(partner);
                        z = high;
                        break;
                    }
                }
            }
        }
    }

    /** Whether a zone bulkhead is within a cell of a pad's column: its pad would stand in a doorway. */
    private boolean bandNear(int x, int floor, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (layout.onZoneBand(x + dx, floor + 1, z + dz) || layout.passage(x + dx, floor + 1, z + dz)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean padClear(int x, int floor, int z) {
        boolean clear = layout.inside(x, floor, z);
        for (int level = 1; level <= 3 && clear; level++) {
            clear = layout.interiorAt(x, floor + level, z);
        }
        return clear && !layout.keptOut(x, floor + 1, z);
    }

    private void pads(List<CoscoLayout.Reservation> into, String bank, int floor, int[][] cells) {
        int deck = layout.deckNumber(floor);
        int n = 0;
        for (int[] xz : cells) {
            BlockCell pad = new BlockCell(xz[0], floor, xz[1]);
            if (!padClear(pad.x(), floor, pad.z())) {
                continue;
            }
            n++;
            String label = String.format(Locale.ROOT, "Deck %d %s pad %d", deck, bank, n);
            int zone = layout.zoneOf(pad.x(), floor + 1, pad.z());
            CoscoLayout.Reservation r = new CoscoLayout.Reservation(CoscoLayout.ReservationKind.TURBOLIFT_PAD, label,
                    pad, Optional.empty(), zone, Optional.of(new BlockCell(pad.x(), floor + 1, pad.z())), bank);
            into.add(r);
            layout.ledger.add(r);
            reservedInterior.add(new BlockCell(pad.x(), floor + 1, pad.z()));
        }
    }

    private void bank(String name, List<CoscoLayout.Reservation> pads) {
        if (!pads.isEmpty()) {
            layout.liftBanks.add(new CoscoLayout.LiftBank(name, List.copyOf(pads)));
        }
    }

    // ------------------------------------------------------------------ furniture

    void furnish() {
        for (Map.Entry<CoscoLayout.Room, Slot> entry : slotOf.entrySet()) {
            CoscoLayout.Room room = entry.getKey();
            Slot slot = entry.getValue();
            List<Blueprint> templates = CoscoRooms.templates(room.kind());
            // A compact hull's rooms are smaller than the Cosco's, so a template that does not fit with its front
            // to the door may fit turned a quarter: the door-ward way is still tried first.
            List<BlockFacing> facings = new ArrayList<>(List.of(slot.doorward()));
            if (layout.shape().tuning().compactPlan()) {
                for (BlockFacing other : new BlockFacing[] {BlockFacing.NORTH, BlockFacing.EAST, BlockFacing.SOUTH,
                    BlockFacing.WEST}) {
                    if (other != slot.doorward()) {
                        facings.add(other);
                    }
                }
            }
            boolean furnished = false;
            search:
            for (Blueprint template : templates) {
                for (BlockFacing facing : facings) {
                    Blueprint turned = turned(template, facing);
                    BlockCell origin = originOf(slot);
                    if (facing != slot.doorward() && blocksApproach(slot, turned, origin)) {
                        continue;
                    }
                    boolean fits = true;
                    for (BlockCell local : turned.blocks().keySet()) {
                        BlockCell cell = origin.offset(local.x(), local.y(), local.z());
                        BlockCell floorCell = new BlockCell(cell.x(), slot.floor() + 1, cell.z());
                        if (!slot.member().test(floorCell) || !layout.interiorAt(cell.x(), cell.y(), cell.z())
                                || reservedInterior.contains(floorCell)
                                || layout.keptOut(cell.x(), cell.y(), cell.z())
                                || !layout.interiorAt(cell.x(), slot.floor() + 1, cell.z())) {
                            fits = false;
                            break;
                        }
                    }
                    if (fits) {
                        placements.add(new Placement(turned, origin));
                        furnished = true;
                        break search;
                    }
                }
            }
            if (!furnished && !templates.isEmpty()) {
                layout.bareRooms.merge(room.kind().toString(), 1, Integer::sum);
            }
        }
        layout.features.add(new Furniture(this));
        for (SaucerPlan.Merge merge : saucerMerges) {
            layout.features.add(new SaucerRoomFittings(layout, merge, kindOfMerge(merge)));
        }
    }

    /**
     * Whether furniture turned away from the door would stand in the way in: on the room's anchor, which is where
     * its zone's air is seeded and its stairs and corridors arrive, or on the line from the anchor to the door.
     * Furniture turned toward the door leaves that line clear by its design; turned another way it has to be
     * checked.
     */
    private static boolean blocksApproach(Slot slot, Blueprint turned, BlockCell origin) {
        BlockCell anchor = slot.anchor();
        BlockFacing toward = slot.doorward();
        for (BlockCell local : turned.blocks().keySet()) {
            BlockCell cell = origin.offset(local.x(), local.y(), local.z());
            if (cell.y() <= slot.floor() || cell.y() > slot.floor() + 3) {
                continue;
            }
            for (int along = 0; along <= APPROACH_CELLS; along++) {
                for (int across = 0; across <= 0; across++) {
                    int x = anchor.x() + toward.stepX() * along + toward.stepZ() * across;
                    int z = anchor.z() + toward.stepZ() * along + toward.stepX() * across;
                    if (cell.x() == x && cell.z() == z) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** How many cells from a room's anchor toward its door furniture turned another way must leave clear. */
    private static final int APPROACH_CELLS = 3;

    private CoscoRooms.Kind kindOfMerge(SaucerPlan.Merge merge) {
        return assigned.get(key(CoscoShape.Region.SAUCER, merge.floors().get(0),
                "m" + slotPlace(merge.firstBand(), merge.sector(), merge.half(), 0)));
    }

    private Blueprint turned(Blueprint template, BlockFacing facing) {
        String k = System.identityHashCode(template) + "/" + facing;
        return turnedCache.computeIfAbsent(k, x -> template.turned(facing));
    }

    /** The furniture of every room: one feature that paints each placement meeting a section. */
    static final class Furniture implements CoscoFeature {
        private final List<Placement> placements;
        private final List<BlockRegion> boxes = new ArrayList<>();
        private final BlockRegion box;

        Furniture(LayoutFit fit) {
            this.placements = fit.placements;
            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxY = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (Placement p : placements) {
                int[] e = CoscoRooms.extent(p.template());
                int lo = Integer.MAX_VALUE;
                int hi = Integer.MIN_VALUE;
                for (BlockCell cell : p.template().blocks().keySet()) {
                    lo = Math.min(lo, cell.y());
                    hi = Math.max(hi, cell.y());
                }
                BlockRegion b = BlockRegion.between(p.origin().offset(e[0], lo, e[2]),
                        p.origin().offset(e[1], hi, e[3]));
                boxes.add(b);
                minX = Math.min(minX, b.min().x());
                minY = Math.min(minY, b.min().y());
                minZ = Math.min(minZ, b.min().z());
                maxX = Math.max(maxX, b.max().x());
                maxY = Math.max(maxY, b.max().y());
                maxZ = Math.max(maxZ, b.max().z());
            }
            this.box = placements.isEmpty() ? BlockRegion.of(new BlockCell(0, 0, 0))
                    : BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
        }

        @Override
        public BlockRegion box() {
            return box;
        }

        @Override
        public Phase phase() {
            return Phase.FITTING;
        }

        @Override
        public void paint(SectionCanvas c) {
            for (int i = 0; i < placements.size(); i++) {
                if (!c.meets(boxes.get(i))) {
                    continue;
                }
                Placement p = placements.get(i);
                for (Map.Entry<BlockCell, Blueprint.Placement> block : p.template().blocks().entrySet()) {
                    BlockCell local = block.getKey();
                    int x = p.origin().x() + local.x();
                    int y = p.origin().y() + local.y();
                    int z = p.origin().z() + local.z();
                    if (c.contains(x, y, z) && c.interior(x, y, z) && c.isEmpty(x, y, z)) {
                        c.set(x, y, z, CoscoBlocks.of(block.getValue().type()), block.getValue().facing().orElse(null));
                    }
                }
            }
        }
    }
}
