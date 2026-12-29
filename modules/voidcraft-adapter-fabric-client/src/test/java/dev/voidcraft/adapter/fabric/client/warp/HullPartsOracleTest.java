package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.SectionPos;
import org.junit.jupiter.api.Test;

/**
 * The kept parts against a fresh build, after every hit: whatever a fresh build would draw differently in a part, that
 * part is among those made again, and what is seen is what a fresh build sees. Her box is her blocks' own, as the
 * engine's is, so hits at her ends grow and shrink it. No game.
 */
class HullPartsOracleTest {

    private static final int W = 64;
    private static final int H = 40;
    private static final int D = 64;

    /** Blocks by cell, 0 air, 2 glass (hides nothing), anything else fills its cell. */
    private static final class Yard {
        private final int[] blocks = new int[W * H * D];

        int get(int x, int y, int z) {
            return x < 0 || y < 0 || z < 0 || x >= W || y >= H || z >= D ? 0 : blocks[(z * H + y) * W + x];
        }

        void put(int x, int y, int z, int block) {
            if (x >= 0 && y >= 0 && z >= 0 && x < W && y < H && z < D) {
                blocks[(z * H + y) * W + x] = block;
            }
        }

        /** Her box: where her blocks are, as the engine has it. */
        BlockRegion box() {
            int x0 = W;
            int y0 = H;
            int z0 = D;
            int x1 = -1;
            int y1 = -1;
            int z1 = -1;
            for (int z = 0; z < D; z++) {
                for (int y = 0; y < H; y++) {
                    for (int x = 0; x < W; x++) {
                        if (get(x, y, z) != 0) {
                            x0 = Math.min(x0, x);
                            y0 = Math.min(y0, y);
                            z0 = Math.min(z0, z);
                            x1 = Math.max(x1, x);
                            y1 = Math.max(y1, y);
                            z1 = Math.max(z1, z);
                        }
                    }
                }
            }
            return BlockRegion.between(new BlockCell(x0, y0, z0), new BlockCell(x1, y1, z1));
        }

        HullParts.Section section(long at) {
            int sx = SectionPos.x(at) << 4;
            int sy = SectionPos.y(at) << 4;
            int sz = SectionPos.z(at) << 4;
            int[] copy = new int[4096];
            for (int cell = 0; cell < 4096; cell++) {
                copy[cell] = get(sx + (cell & 15), sy + (cell >> 8), sz + (cell >> 4 & 15));
            }
            return new HullParts.Section() {
                @Override
                public long at() {
                    return at;
                }

                @Override
                public int block(int cell) {
                    return copy[cell];
                }

                @Override
                public boolean solid(int cell) {
                    return copy[cell] != 0 && copy[cell] != 2;
                }
            };
        }

        List<HullParts.Section> sections(LongSet all) {
            List<HullParts.Section> read = new ArrayList<>();
            all.forEach((long at) -> read.add(section(at)));
            return read;
        }
    }

    private static boolean inside(BlockRegion box, int x, int y, int z) {
        return HullParts.within(box, x, y, z);
    }

    /**
     * What a build would draw in each part: every block it would go through (in her box and showing a face), what it
     * is, which of its sides show, and every block round it, which its faces' culling and shade are made from.
     */
    private static Map<Long, Long> drawn(Yard yard, BlockRegion box, HullShell shell, int partBits) {
        Map<Long, Long> parts = new HashMap<>();
        int by = 4 + partBits;
        for (int z = box.min().z(); z <= box.max().z(); z++) {
            for (int y = box.min().y(); y <= box.max().y(); y++) {
                for (int x = box.min().x(); x <= box.max().x(); x++) {
                    int block = yard.get(x, y, z);
                    int cx = x - box.min().x();
                    int cy = y - box.min().y();
                    int cz = z - box.min().z();
                    if (block == 0 || !shell.shows(cx, cy, cz)) {
                        continue;
                    }
                    long sign = ((long) x * 73_856_093L) ^ ((long) y * 19_349_663L) ^ ((long) z * 83_492_791L);
                    sign = sign * 31 + block;
                    for (int side = 0; side < 6; side++) {
                        sign = sign * 2 + (shell.shows(cx, cy, cz, side) ? 1 : 0);
                    }
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            for (int dx = -1; dx <= 1; dx++) {
                                sign = sign * 7 + yard.get(x + dx, y + dy, z + dz);
                            }
                        }
                    }
                    parts.merge(SectionPos.asLong(x >> by, y >> by, z >> by), sign * 0x9E3779B97F4A7C15L, Long::sum);
                }
            }
        }
        return parts;
    }

    private static HullShell fresh(Yard yard, BlockRegion box) {
        HullParts parts = new HullParts(16);
        parts.take(box, yard.sections(HullParts.beyond(null, box)));
        return parts.shell();
    }

    private static Yard ship(Random random) {
        Yard yard = new Yard();
        // A hull of decks and rooms, with a hangar at one end and a few windows.
        int x0 = 6 + random.nextInt(4);
        int x1 = W - 7 - random.nextInt(4);
        for (int x = x0; x <= x1; x++) {
            for (int y = 8; y <= 30; y++) {
                for (int z = 10; z <= 50; z++) {
                    boolean skin = x == x0 || x == x1 || y == 8 || y == 30 || z == 10 || z == 50;
                    boolean deck = y % 6 == 2;
                    boolean wall = x % 9 == 0 || z % 11 == 0 || x % 16 == 15 || z % 16 == 0 || y == 16;
                    if (skin || deck || wall) {
                        yard.put(x, y, z, 1 + random.nextInt(3) == 2 ? 3 : 1);
                    }
                }
            }
        }
        for (int i = 0; i < 12; i++) {
            yard.put(x0 + 1 + random.nextInt(x1 - x0 - 1), 9 + random.nextInt(20), 10, 2);
        }
        for (int y = 15; y <= 25; y++) {
            for (int z = 20; z <= 35; z++) {
                yard.put(x1, y, z, 0);
            }
        }
        yard.put(20, 20, 30, 1);
        return yard;
    }

    private static void check(long seed, int partBlocks) {
        Random random = new Random(seed);
        Yard yard = ship(random);
        HullParts kept = new HullParts(partBlocks);
        int bits = 27 - Integer.numberOfLeadingZeros(partBlocks);
        BlockRegion box = yard.box();
        kept.take(box, yard.sections(HullParts.beyond(null, box)));
        Map<Long, Long> before = drawn(yard, box, fresh(yard, box), bits);
        for (int step = 0; step < 12; step++) {
            // A hit: a few blocks gone or put, now and then out at her ends, so that her box changes.
            LongOpenHashSet dirty = new LongOpenHashSet();
            // Half of them where two parts meet, where a part that is left out shows first.
            int cx = random.nextBoolean() ? 16 * (1 + random.nextInt(3)) - random.nextInt(2) : random.nextInt(W);
            int cy = random.nextBoolean() ? 16 * (1 + random.nextInt(1)) - random.nextInt(2) : random.nextInt(H);
            int cz = random.nextBoolean() ? 16 * (1 + random.nextInt(3)) - random.nextInt(2) : random.nextInt(D);
            int n = 1 + random.nextInt(12);
            for (int i = 0; i < n; i++) {
                int x = Math.max(0, Math.min(W - 1, cx + random.nextInt(5) - 2));
                int y = Math.max(0, Math.min(H - 1, cy + random.nextInt(5) - 2));
                int z = Math.max(0, Math.min(D - 1, cz + random.nextInt(5) - 2));
                int block = random.nextInt(3) == 0 ? 0 : random.nextInt(4);
                if (yard.get(x, y, z) != block) {
                    yard.put(x, y, z, block);
                    if (inside(box, x, y, z)) {
                        dirty.add(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
                    }
                }
            }
            if (yard.get(20, 20, 30) != 1) {
                yard.put(20, 20, 30, 1);
                dirty.add(SectionPos.asLong(1, 1, 1));
            }
            BlockRegion now = yard.box();
            // What start() reads: the sections marked, of those in her box, and those of the box that are new.
            LongOpenHashSet read = new LongOpenHashSet();
            for (long at : dirty) {
                if (touches(now, at)) {
                    read.add(at);
                }
            }
            if (!now.equals(box)) {
                read.addAll(HullParts.beyond(box, now));
            }
            LongSet again = kept.take(now, yard.sections(read));
            HullShell truth = fresh(yard, now);
            for (int x = -1; x <= now.max().x() - now.min().x() + 1; x++) {
                for (int y = -1; y <= now.max().y() - now.min().y() + 1; y++) {
                    for (int z = -1; z <= now.max().z() - now.min().z() + 1; z++) {
                        for (int side = 0; side < 6; side++) {
                            assertEquals(truth.seen(x, y, z, side), kept.shell().seen(x, y, z, side),
                                    "seed " + seed + " step " + step + ": " + x + "," + y + "," + z + " from " + side);
                        }
                    }
                }
            }
            Map<Long, Long> after = drawn(yard, now, truth, bits);
            Map<Long, Long> all = new HashMap<>(before);
            all.putAll(after);
            for (long part : all.keySet()) {
                if (!before.getOrDefault(part, 0L).equals(after.getOrDefault(part, 0L))) {
                    assertTrue(again.contains(part), "seed " + seed + " step " + step + ": part "
                            + SectionPos.x(part) + "," + SectionPos.y(part) + "," + SectionPos.z(part)
                            + " changed and is not made again; box " + box + " -> " + now);
                }
            }
            before = after;
            box = now;
        }
    }

    private static boolean touches(BlockRegion box, long section) {
        int x = SectionPos.x(section);
        int y = SectionPos.y(section);
        int z = SectionPos.z(section);
        return x >= box.min().x() >> 4 && x <= box.max().x() >> 4 && y >= box.min().y() >> 4
                && y <= box.max().y() >> 4 && z >= box.min().z() >> 4 && z <= box.max().z() >> 4;
    }

    @Test
    void everyPartAFreshBuildWouldDrawDifferentlyIsMadeAgain() {
        for (long seed = 1; seed <= 4; seed++) {
            check(seed, 16);
            check(seed, 32);
        }
    }
}
