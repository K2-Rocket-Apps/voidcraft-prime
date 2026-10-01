package dev.voidcraft.bootstrap.scenario.cosco;

import java.util.ArrayList;
import java.util.List;

/**
 * A nacelle's deck plan: a spine corridor along its axis on every deck, engine rooms either side, and
 * three pressure zones — aft, amidships where the pylon arrives, and forward under the bussard
 * collector — each opening with its bulkhead row and a cross corridor.
 *
 * <p>The plan is written for the port nacelle and mirrored for the starboard one about the ship's
 * centreline ({@code x → −1 − x}), so the two are exact mirror images cell for cell.
 */
final class NacellePlan {

    static final String[] ZONE_NAMES = {"aft", "amidships", "forward"};
    static final int ROOM_TARGET = 11;

    /** What a cell of a nacelle is. */
    enum Kind {
        SPINE, CROSS, WALL, DOORWAY, ROOM
    }

    /** Where a cell lies. */
    static final class Where {
        Kind kind;
        int zone;
        int roomIndex;
        boolean outboard;
    }

    private final CoscoShape.Capsule capsule;
    private final boolean mirrored;
    private final int axis;
    private final int rear;
    private final int front;
    private final int[] boundaries;
    private final int pylonCross;
    private final int[][] roomWalls;

    /**
     * A nacelle's plan.
     *
     * @param capsule the nacelle
     * @param pylon its pylon
     * @param mirrored true for the starboard nacelle
     */
    NacellePlan(CoscoShape.Capsule capsule, CoscoShape.Pylon pylon, boolean mirrored) {
        this.capsule = capsule;
        this.mirrored = mirrored;
        this.axis = (int) Math.round(Math.abs(capsule.cx()));
        this.rear = (int) Math.floor(capsule.rearZ());
        this.front = (int) Math.ceil(capsule.frontZ());
        double tipZ = pylon.centreZAt(1.0);
        int first = (int) Math.floor(tipZ - pylon.halfChordAt(1.0) - 8.0);
        int second = first + (int) Math.round((front - first) / 2.0);
        this.boundaries = new int[] {first, second};
        this.pylonCross = (int) Math.round(tipZ);
        roomWalls = new int[3][];
        for (int j = 0; j < 3; j++) {
            int from = j == 0 ? rear : boundaries[j - 1] + 5;
            int to = j == 2 ? front : boundaries[j] - 1;
            List<Integer> walls = new ArrayList<>();
            int span = to - from + 1;
            int rooms = Math.max(1, (int) Math.round(span / (double) ROOM_TARGET));
            for (int i = 1; i < rooms; i++) {
                int wall = from + (int) Math.round(i * (span + 1) / (double) rooms) - 1;
                if (Math.abs(wall - pylonCross) > 2) {
                    walls.add(wall);
                }
            }
            roomWalls[j] = walls.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    CoscoShape.Capsule capsule() {
        return capsule;
    }

    boolean mirrored() {
        return mirrored;
    }

    /** @return the port-local x of the axis cell: the spine is {@code axis − 2 .. axis + 1} */
    int axis() {
        return axis;
    }

    /** @return hull x for a port-local x */
    int hullX(int portLocalX) {
        return mirrored ? -1 - portLocalX : portLocalX;
    }

    /** @return port-local x for a hull x */
    int localX(int x) {
        return mirrored ? -1 - x : x;
    }

    int zoneAt(int z) {
        return z < boundaries[0] ? 0 : z < boundaries[1] ? 1 : 2;
    }

    /** @return the zone its pylon belongs to: amidships */
    int pylonZone() {
        return 1;
    }

    int[] boundaries() {
        return boundaries.clone();
    }

    /** @return the rows of the cross corridor where the pylon's crawlway arrives */
    int[] pylonCross() {
        return new int[] {pylonCross - 1, pylonCross + 1};
    }

    int[] crossCorridor(int zone) {
        if (zone == 0) {
            return new int[] {boundaries[0] - 3, boundaries[0] - 1};
        }
        int b = boundaries[zone - 1];
        return new int[] {b + 1, b + 3};
    }

    int[] roomRows(int zone) {
        if (zone == 0) {
            return new int[] {rear, boundaries[0] - 5};
        }
        return new int[] {boundaries[zone - 1] + 5, zone == 2 ? front : boundaries[zone] - 1};
    }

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

    void locate(int x, int y, int z, Where into) {
        int lx = localX(x);
        int level = CoscoSpec.levelOf(y);
        int zone = zoneAt(z);
        into.zone = zone;
        int[] cross = crossCorridor(zone);
        int[] pylon = pylonCross();
        if ((z >= cross[0] && z <= cross[1]) || (z >= pylon[0] && z <= pylon[1])) {
            into.kind = Kind.CROSS;
            return;
        }
        if (lx >= axis - 2 && lx <= axis + 1) {
            into.kind = Kind.SPINE;
            return;
        }
        int[] rows = roomRows(zone);
        if (z < rows[0] || z > rows[1]) {
            into.kind = Kind.WALL;
            return;
        }
        boolean outboard = lx > axis + 1;
        into.outboard = outboard;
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
        int[] span = roomSpan(zone, index);
        // The pylon's cross corridor splits a room; each half keeps a door on the spine.
        int lo = span[0];
        int hi = span[1];
        if (pylon[0] > lo && pylon[1] < hi) {
            if (z < pylon[0]) {
                hi = pylon[0] - 1;
            } else {
                lo = pylon[1] + 1;
            }
        }
        int mid = (lo + hi) / 2;
        boolean doorRow = (z == mid || z == mid + 1) && level >= 1 && level <= 3;
        if (lx == axis - 3 || lx == axis + 2) {
            into.kind = doorRow ? Kind.DOORWAY : Kind.WALL;
            return;
        }
        into.kind = Kind.ROOM;
    }
}
