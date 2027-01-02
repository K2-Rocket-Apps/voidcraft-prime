package dev.voidcraft.client.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0148 D11: the skin is the outside of the hull only, and its distances run along the surface. */
class HullSkinTest {

    /** A hollow 6-block cube at the origin, walls one block thick, with a room inside. */
    private static HullSkin.Snapshot hollowCube(boolean holed) {
        int size = 6;
        boolean[] solid = new boolean[size * size * size];
        int[] colour = new int[solid.length];
        for (int z = 0; z < size; z++) {
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    boolean wall = x == 0 || y == 0 || z == 0 || x == size - 1 || y == size - 1 || z == size - 1;
                    int index = x + size * (y + size * z);
                    solid[index] = wall;
                    colour[index] = 0x808080 + x;
                }
            }
        }
        if (holed) {
            solid[0 + size * (2 + size * 2)] = false;
        }
        return new HullSkin.Snapshot(100, 64, -40, size, size, size, solid, colour);
    }

    @Test
    @DisplayName("a closed hull's skin is its outer faces only: none of its room's walls")
    void outsideOnly() {
        HullSkin skin = HullSkin.build(hollowCube(false), List.of());
        assertEquals(6 * 36, skin.size());
        for (int face = 0; face < skin.size(); face++) {
            int[] d = HullSkin.DIRECTIONS[skin.direction(face)];
            int nx = skin.x(face) + d[0] - 100;
            int ny = skin.y(face) + d[1] - 64;
            int nz = skin.z(face) + d[2] + 40;
            boolean outward = nx < 0 || ny < 0 || nz < 0 || nx > 5 || ny > 5 || nz > 5;
            assertTrue(outward, "face " + face + " looks into the room");
        }
        assertFalse(skin.cut());
    }

    @Test
    @DisplayName("each face tells which of its cell's neighbours are hull, also at the edge of the box")
    void whatIsBeside() {
        HullSkin.Snapshot cube = hollowCube(true);
        HullSkin skin = HullSkin.build(cube, List.of());
        int seen = 0;
        for (int face = 0; face < skin.size(); face++) {
            for (int d = 0; d < 6; d++) {
                int nx = skin.x(face) + HullSkin.DIRECTIONS[d][0] - 100;
                int ny = skin.y(face) + HullSkin.DIRECTIONS[d][1] - 64;
                int nz = skin.z(face) + HullSkin.DIRECTIONS[d][2] + 40;
                boolean inside = nx >= 0 && ny >= 0 && nz >= 0 && nx < 6 && ny < 6 && nz < 6;
                boolean hull = inside && cube.solid()[nx + 6 * (ny + 6 * nz)];
                assertEquals(hull, (skin.beside(face) >> d & 1) == 1, "face " + face + ", neighbour " + d);
                seen += hull ? 1 : 0;
            }
            assertEquals(0, skin.beside(face) >> skin.direction(face) & 1, "a face opens onto air");
        }
        assertTrue(seen > 500, "neighbours seen: " + seen);
    }

    @Test
    @DisplayName("a hole lets the outside in: the room's walls become skin too")
    void aHoleOpensTheRoom() {
        HullSkin skin = HullSkin.build(hollowCube(true), List.of());
        assertTrue(skin.size() > 6 * 36, "the room's inner faces join the skin: " + skin.size());
    }

    @Test
    @DisplayName("a hole held shut by a breach field keeps the room out of the skin, and is not skin itself")
    void aSealedHoleKeepsTheRoomOut() {
        HullSkin.Snapshot holed = hollowCube(true);
        boolean[] sealed = new boolean[holed.solid().length];
        sealed[0 + 6 * (2 + 6 * 2)] = true;
        HullSkin skin = HullSkin.build(new HullSkin.Snapshot(holed.minX(), holed.minY(), holed.minZ(), holed.sizeX(),
                holed.sizeY(), holed.sizeZ(), holed.solid(), holed.colour(), sealed), List.of());
        // The closed cube's 216 faces less the one the field stands in.
        assertEquals(6 * 36 - 1, skin.size());
        for (int face = 0; face < skin.size(); face++) {
            int[] d = HullSkin.DIRECTIONS[skin.direction(face)];
            int nx = skin.x(face) + d[0] - 100;
            int ny = skin.y(face) + d[1] - 64;
            int nz = skin.z(face) + d[2] + 40;
            assertTrue(nx < 0 || ny < 0 || nz < 0 || nx > 5 || ny > 5 || nz > 5, "face " + face + " looks inward");
        }
    }

    @Test
    @DisplayName("distance from an emitter is the server's: centre to centre, the front reaching the far side last")
    void serverDistance() {
        // An emitter in the room under the middle of the top face.
        HullSkin skin = HullSkin.build(hollowCube(false), List.<int[]>of(new int[] {102, 68, -38}));
        float nearest = Float.MAX_VALUE;
        float top = 0;
        float bottom = 0;
        for (int face = 0; face < skin.size(); face++) {
            float d = skin.distance(0, face);
            assertTrue(d < HullSkin.UNREACHED, "an emitter given no radius reaches every face");
            double dx = skin.x(face) - 102;
            double dy = skin.y(face) - 68;
            double dz = skin.z(face) + 38;
            assertEquals(Math.sqrt(dx * dx + dy * dy + dz * dz), d, 1e-5, "HullFieldSystem#distance, cell to cell");
            nearest = Math.min(nearest, d);
            if (skin.direction(face) == 2) {
                top = Math.max(top, d);
            }
            if (skin.direction(face) == 3) {
                bottom = Math.max(bottom, d);
            }
        }
        assertTrue(nearest <= 1.0f, "the cell beside the emitter is nearly at zero: " + nearest);
        assertTrue(bottom > top, "the bottom is reached after any of the top: " + bottom + " " + top);
    }

    @Test
    @DisplayName("an emitter covers exactly the cells within its radius, a cell on the radius included")
    void radiusIsTheServers() {
        HullSkin.Emitter emitter = new HullSkin.Emitter(0, 0, 0, 5);
        assertEquals(5.0f, HullSkin.distance(emitter, 3, 4, 0), 1e-6, "on the radius: covered (ExteriorShell#within)");
        assertEquals(HullSkin.UNREACHED, HullSkin.distance(emitter, 3, 4, 1), "just beyond: not covered");
        assertEquals(HullSkin.UNREACHED, HullSkin.distance(new HullSkin.Emitter(0, 0, 0, 0), 1, 0, 0));
        assertEquals(0.0f, HullSkin.distance(new HullSkin.Emitter(0, 0, 0, 0), 0, 0, 0));
        // Shipyard coordinates: millions of blocks out, still exact.
        HullSkin.Emitter far = new HullSkin.Emitter(28_000_000, 64, -28_000_000, 64);
        assertEquals(64.0f, HullSkin.distance(far, 28_000_064, 64, -28_000_000), 1e-6);
    }

    @Test
    @DisplayName("Issue #600: a capital hull keeps every exterior face, end to end; nothing stops part-way along her")
    void aCapitalHullIsNeverCut() {
        // A 40 x 20 x 400 hollow hull, 400 blocks long, with machinery (ribs) standing in her rooms.
        int sx = 40;
        int sy = 20;
        int sz = 400;
        boolean[] solid = new boolean[sx * sy * sz];
        for (int z = 0; z < sz; z++) {
            for (int y = 0; y < sy; y++) {
                for (int x = 0; x < sx; x++) {
                    boolean wall = x == 0 || y == 0 || z == 0 || x == sx - 1 || y == sy - 1 || z == sz - 1;
                    // Ribs every fourth block along her, inside: interior structure, never skin.
                    boolean rib = (z % 4 == 0) && (x == 2 || x == sx - 3) && y > 0 && y < sy - 1;
                    solid[x + sx * (y + sy * z)] = wall || rib;
                }
            }
        }
        HullSkin.Snapshot base = new HullSkin.Snapshot(0, 0, 0, sx, sy, sz, solid, new int[solid.length]);
        HullSkin skin = HullSkin.build(base, List.of());
        int closed = 2 * (sx * sy + sx * sz + sy * sz);
        assertEquals(closed, skin.size(), "every outer face, none of her rooms' or her machinery's");
        assertFalse(skin.cut());
        assertEquals(0, skin.faceMinZ());
        assertEquals(sz - 1, skin.faceMaxZ(), "the skin reaches her far end");
        // Twenty emitters along her spine, each reaching 32 blocks: every face is covered by one of them.
        List<int[]> spine = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            spine.add(new int[] {sx / 2, sy / 2, i * (sz - 1) / 19, 32});
        }
        HullSkin covered = HullSkin.build(base, spine);
        for (int face = 0; face < covered.size(); face++) {
            boolean reached = false;
            for (int e = 0; e < covered.emitters(); e++) {
                reached |= covered.distance(e, face) < HullSkin.UNREACHED;
            }
            assertTrue(reached, "face " + face + " at z=" + covered.z(face) + " is covered by no emitter");
        }
    }

    @Test
    @DisplayName("Issue #600: a box short of her is caught at its pad, on the side she runs past it")
    void aShortBoxIsCaught() {
        boolean[] closed = hollowCube(false).solid();
        // The cube fills its own box wall to wall: read as a padded box, every side's pad holds hull.
        boolean[] all = HullSkin.padHolds(closed, 6, 6, 6);
        for (boolean side : all) {
            assertTrue(side);
        }
        // Properly padded (one cell of air all round), nothing is caught.
        int s = 8;
        boolean[] padded = new boolean[s * s * s];
        for (int z = 1; z < s - 1; z++) {
            for (int y = 1; y < s - 1; y++) {
                for (int x = 1; x < s - 1; x++) {
                    padded[x + s * (y + s * z)] = closed[(x - 1) + 6 * ((y - 1) + 6 * (z - 1))];
                }
            }
        }
        assertEquals(List.of(false, false, false, false, false, false), asList(HullSkin.padHolds(padded, s, s, s)));
        // Her bow pokes through the +z pad only.
        padded[3 + s * (3 + s * (s - 1))] = true;
        assertEquals(List.of(false, false, false, false, false, true), asList(HullSkin.padHolds(padded, s, s, s)));
    }

    private static List<Boolean> asList(boolean[] flags) {
        List<Boolean> out = new java.util.ArrayList<>();
        for (boolean flag : flags) {
            out.add(flag);
        }
        return out;
    }

    @Test
    @DisplayName("Issue #600: a skin of more faces than the old 60,000 cap builds whole")
    void moreThanTheOldCap() {
        // Separate blocks, each with all six faces exposed: 200 x 60 = 12,000 of them, 72,000 faces.
        int sx = 400;
        int sy = 2;
        int sz = 120;
        boolean[] solid = new boolean[sx * sy * sz];
        int pillars = 0;
        for (int z = 0; z < sz; z += 2) {
            for (int x = 0; x < sx; x += 2) {
                solid[x + sx * (0 + sy * z)] = true;
                pillars++;
            }
        }
        HullSkin skin = HullSkin.build(new HullSkin.Snapshot(0, 0, 0, sx, sy, sz, solid, new int[solid.length]),
                List.of());
        assertEquals(pillars * 6, skin.size());
        assertTrue(skin.size() > 60_000);
        assertEquals(sz - 2, skin.faceMaxZ(), "the last row is in the skin");
    }
}
