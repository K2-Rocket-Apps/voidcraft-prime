package dev.voidcraft.bootstrap.scenario.cosco;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The secondary hull's deck plan: a spine corridor down the centreline, a side corridor either side on
 * the decks wide enough for one, a cross corridor at the head of every pressure zone, and rooms
 * between them, the same on every deck.
 *
 * <p>Across the hull ({@code x}): the spine is four wide, {@code −2..1}, walled at {@code −3} and
 * {@code 2}; inner rooms run from the spine wall to a side corridor ({@code 13..15} to port, {@code
 * −16..−14} to starboard), and outer rooms from the side corridor to the hull. On a deck too narrow
 * for a side corridor the inner rooms run to the hull. Along the keel ({@code z}) the hull is cut into
 * pressure zones about 48 long; each zone opens with its bulkhead row, a cross corridor three wide and
 * a wall, then rooms about ten long to the next zone's bulkhead. Inner rooms open onto the spine, outer
 * rooms onto their side corridor, and the cross corridors join them all.
 */
final class SecondaryPlan {

    static final int SPINE_LO = -2;
    static final int SPINE_HI = 1;
    static final int SIDE_INNER = 13;
    static final int SIDE_OUTER = 15;
    /** A side corridor needs this much hull beyond its outer wall for a room. */
    static final int OUTER_ROOM_MIN = 6;
    static final int ZONE_TARGET = 48;
    /** TEMP-KNOB: experiment only. */
    static volatile int TEMP_MIN_ZONES = 2;
    static final int ROOM_TARGET = 11;

    /** What a cell of the secondary hull is. */
    enum Kind {
        SPINE, SIDE, CROSS, WALL, DOORWAY, ROOM
    }

    /** Where a cell lies; reused per canvas. */
    static final class Where {
        Kind kind;
        int zone;
        int roomIndex;
        /** 0 inner starboard, 1 inner port, 2 outer starboard, 3 outer port. */
        int column;
        boolean sideCorridor;
    }

    private final CoscoShape.Ellipsoid hull;
    private final int stern;
    private final int bow;
    private final int[] boundaries;
    private final int[][] roomWalls;
    /** Rooms whose doorways moved, by {@code zone * 1000 + index}: each {low floor, high floor, first row}. */
    private final Map<Integer, List<int[]>> movedDoors = new HashMap<>();

    SecondaryPlan(CoscoShape shape) {
        this.hull = shape.secondary();
        this.stern = (int) Math.floor(hull.sternZ());
        this.bow = (int) Math.ceil(hull.bowZ());
        int length = bow - stern;
        int zones = Math.max(Math.max(2, TEMP_MIN_ZONES), (int) Math.round(length / (double) ZONE_TARGET)); // TEMP-KNOB
        boundaries = new int[zones - 1];
        for (int j = 1; j < zones; j++) {
            boundaries[j - 1] = stern + (int) Math.round(j * length / (double) zones);
        }
        roomWalls = new int[zones][];
        for (int j = 0; j < zones; j++) {
            int from = j == 0 ? stern : boundaries[j - 1] + 5;
            int to = j == zones - 1 ? bow : boundaries[j] - 1;
            if (j == 0) {
                to = boundaries[0] - 5;
            }
            int span = to - from + 1;
            int rooms = Math.max(1, (int) Math.round(span / (double) ROOM_TARGET));
            List<Integer> walls = new ArrayList<>();
            for (int i = 1; i < rooms; i++) {
                walls.add(from + (int) Math.round(i * (span + 1) / (double) rooms) - 1);
            }
            roomWalls[j] = walls.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    CoscoShape.Ellipsoid hull() {
        return hull;
    }

    int stern() {
        return stern;
    }

    int bow() {
        return bow;
    }

    int zoneCount() {
        return boundaries.length + 1;
    }

    /** @return the first row of each zone after the sternmost: where its bulkhead stands */
    List<Integer> boundaries() {
        List<Integer> list = new ArrayList<>();
        for (int b : boundaries) {
            list.add(b);
        }
        return Collections.unmodifiableList(list);
    }

    int zoneAt(int z) {
        int j = 0;
        while (j < boundaries.length && z >= boundaries[j]) {
            j++;
        }
        return j;
    }

    /** @return the rows of a zone's cross corridor, {from, to} */
    int[] crossCorridor(int zone) {
        if (zone == 0) {
            return new int[] {boundaries[0] - 3, boundaries[0] - 1};
        }
        int b = boundaries[zone - 1];
        return new int[] {b + 1, b + 3};
    }

    /** @return the rows of a zone's rooms, {from, to} inclusive */
    int[] roomRows(int zone) {
        if (zone == 0) {
            return new int[] {stern, boundaries[0] - 5};
        }
        int from = boundaries[zone - 1] + 5;
        int to = zone == boundaries.length ? bow : boundaries[zone] - 1;
        return new int[] {from, to};
    }

    /** @return the walls between a zone's rooms along the keel */
    int[] roomWalls(int zone) {
        return roomWalls[zone].clone();
    }

    /**
     * The hull's clear half-width at a height and station: how far from the centreline a cell can be
     * and still be clear of the shell.
     *
     * @param y height
     * @param z station
     * @return half-width in cells, 0 where the hull does not reach
     */
    double halfWidth(double y, double z) {
        double pz = (z - hull.cz()) / hull.rz();
        if (pz < -1.0 || pz > 1.0) {
            return 0.0;
        }
        double scale = hull.scaleAt(pz);
        double py = (y - hull.centreYAt(pz)) / (hull.ry() * scale);
        if (Math.abs(py) >= 1.0) {
            return 0.0;
        }
        return hull.rx() * scale * Math.sqrt(1.0 - py * py);
    }

    /**
     * Whether a deck has side corridors at a station: its narrowest height leaves an outer room there,
     * and at its zone's cross corridor too, so a side corridor always meets the cross corridor that joins
     * it to the spine. (The hull's width along the keel rises to one fullest section and falls away, so
     * wide enough at both ends means wide enough between.)
     */
    boolean hasSideCorridors(int floor, int z) {
        return wideEnough(floor, z) && wideEnough(floor, crossCorridor(zoneAt(z))[0] + 1);
    }

    private boolean wideEnough(int floor, int z) {
        double narrowest = Math.min(halfWidth(floor + 1.5, z + 0.5), halfWidth(floor + 3.5, z + 0.5));
        return narrowest - 2.5 >= SIDE_OUTER + 2 + OUTER_ROOM_MIN;
    }

    /** Mirror a starboard x onto its port equivalent: the plan is symmetric about x = −0.5. */
    static int portX(int x) {
        return x >= 0 ? x : -1 - x;
    }

    void locate(int x, int y, int z, Where into) {
        int floor = CoscoSpec.floorOf(y);
        int level = CoscoSpec.levelOf(y);
        int zone = zoneAt(z);
        into.zone = zone;
        int px = portX(x);
        boolean side = hasSideCorridors(floor, z);
        into.sideCorridor = side;
        int[] cross = crossCorridor(zone);
        if (z >= cross[0] && z <= cross[1]) {
            into.kind = Kind.CROSS;
            return;
        }
        if (px <= SPINE_HI) {
            into.kind = Kind.SPINE;
            return;
        }
        if (side && px >= SIDE_INNER && px <= SIDE_OUTER) {
            into.kind = Kind.SIDE;
            return;
        }
        int[] rows = roomRows(zone);
        boolean roomRow = z >= rows[0] && z <= rows[1];
        // The wall between the cross corridor and the rooms.
        if (!roomRow) {
            into.kind = Kind.WALL;
            return;
        }
        boolean outer = side && px > SIDE_OUTER;
        into.column = (outer ? 2 : 0) + (x >= 0 ? 1 : 0);
        int[] walls = roomWalls[zone];
        int index = 0;
        for (int wall : walls) {
            if (z == wall) {
                into.kind = Kind.WALL;
                return;
            }
            if (z > wall) {
                index++;
            }
        }
        into.roomIndex = index;
        int lo = index == 0 ? rows[0] : walls[index - 1] + 1;
        int hi = index == walls.length ? rows[1] : walls[index] - 1;
        boolean doorRow = level >= 1 && level <= 3 && doorRow(zone, index, floor, z);
        if (px == SPINE_HI + 1) {
            into.kind = doorRow && !outer ? Kind.DOORWAY : Kind.WALL;
            return;
        }
        if (side && px == SIDE_INNER - 1) {
            into.kind = Kind.WALL;
            return;
        }
        if (side && px == SIDE_OUTER + 1) {
            into.kind = doorRow ? Kind.DOORWAY : Kind.WALL;
            return;
        }
        into.kind = Kind.ROOM;
    }

    /**
     * Moves one room's doorways on some decks, onto the spine and its side corridor alike: something
     * crossing the room's middle took them — a stairwell standing in the spine beside it, or a crawlway
     * cutting across it — and the room opens at these rows instead. A room can be given several: each
     * part of a room a crawlway cut in two has its own.
     *
     * @param zone the room's zone
     * @param index the room's index in its zone
     * @param lowFloor the lowest deck moved
     * @param highFloor the highest deck moved
     * @param row the first of the two doorway rows
     */
    void moveDoors(int zone, int index, int lowFloor, int highFloor, int row) {
        movedDoors.computeIfAbsent(zone * 1000 + index, k -> new ArrayList<>())
                .add(new int[] {lowFloor, highFloor, row});
    }

    /**
     * The first of a room's two doorway rows on a deck: the room's middle, unless its doorways moved,
     * when it is the first moved row.
     *
     * @param zone the room's zone
     * @param index the room's index in its zone
     * @param floor the deck's floor
     * @return the row
     */
    int doorRowOf(int zone, int index, int floor) {
        List<int[]> moved = movedDoors.get(zone * 1000 + index);
        if (moved != null) {
            for (int[] m : moved) {
                if (floor >= m[0] && floor <= m[1]) {
                    return m[2];
                }
            }
        }
        int[] span = roomSpan(zone, index);
        return (span[0] + span[1]) / 2;
    }

    /**
     * Whether a room's doorways were moved on a deck.
     *
     * @param zone the room's zone
     * @param index the room's index in its zone
     * @param floor the deck's floor
     * @return true when moved
     */
    boolean doorsMoved(int zone, int index, int floor) {
        List<int[]> moved = movedDoors.get(zone * 1000 + index);
        if (moved != null) {
            for (int[] m : moved) {
                if (floor >= m[0] && floor <= m[1]) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a row is one of a room's doorway rows on a deck.
     *
     * @param zone the room's zone
     * @param index the room's index in its zone
     * @param floor the deck's floor
     * @param z the row
     * @return true on a doorway row
     */
    boolean doorRow(int zone, int index, int floor, int z) {
        List<int[]> moved = movedDoors.get(zone * 1000 + index);
        boolean any = false;
        if (moved != null) {
            for (int[] m : moved) {
                if (floor >= m[0] && floor <= m[1]) {
                    any = true;
                    if (z == m[2] || z == m[2] + 1) {
                        return true;
                    }
                }
            }
        }
        if (any) {
            return false;
        }
        int[] span = roomSpan(zone, index);
        int mid = (span[0] + span[1]) / 2;
        return z == mid || z == mid + 1;
    }

    /**
     * The index of the room whose rows hold a station in a zone, or −1 on a wall or corridor row.
     *
     * @param zone the zone
     * @param z the station
     * @return the room's index
     */
    int roomIndexAt(int zone, int z) {
        for (int index = 0; index < roomsIn(zone); index++) {
            int[] span = roomSpan(zone, index);
            if (z >= span[0] && z <= span[1]) {
                return index;
            }
        }
        return -1;
    }

    /** The first z of a room, inclusive, and its last. */
    int[] roomSpan(int zone, int index) {
        int[] rows = roomRows(zone);
        int[] walls = roomWalls[zone];
        int lo = index == 0 ? rows[0] : walls[index - 1] + 1;
        int hi = index == walls.length ? rows[1] : walls[index] - 1;
        return new int[] {lo, hi};
    }

    int roomsIn(int zone) {
        return roomWalls[zone].length + 1;
    }
}
