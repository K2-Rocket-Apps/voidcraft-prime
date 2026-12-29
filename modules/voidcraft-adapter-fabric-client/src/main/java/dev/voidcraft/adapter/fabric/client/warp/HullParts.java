package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.model.space.BlockRegion;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import net.minecraft.core.SectionPos;

/**
 * What a ship's kept model was made from, and which of its parts must be made again when her blocks are read again. A
 * part is a cube of whole sections on the shipyard's own grid: small ones cost less to make again after a hit, big ones
 * less to draw. Reading a section that has not changed makes nothing again, so a hull kept from one warp to the next
 * costs only what was done to her in between.
 *
 * <p>A face depends on its own block, on the blocks round it, and on whether it can be seen from outside. So a changed
 * section makes the parts within one block of it again, and a hole that lets one look into a room makes the parts again
 * that are seen through it, however far the hole is.
 *
 * <p>Pure; one thread at a time.
 */
final class HullParts {

    /** One section's blocks as they are now. */
    interface Section {
        /** @return the section, as {@link SectionPos#asLong()} */
        long at();

        /** @return a number for the block in a cell, 0 for air; cells run x first, then z, then y */
        int block(int cell);

        /** @return whether that block fills its cell and hides what is behind it */
        boolean solid(int cell);
    }

    private final Long2LongOpenHashMap signs = new Long2LongOpenHashMap();
    /** The sections read, air or not: one never read is not known to be air, and hides what is behind it. */
    private final LongOpenHashSet known = new LongOpenHashSet();
    /** A part is this many sections long, as a power of two. */
    private final int bits;
    private BlockRegion box;
    private HullShell shell;

    /** @param blocks how long a part is, blocks: 16, 32, 64 or 128; anything else is taken as the nearest below */
    HullParts(int blocks) {
        bits = Math.max(0, Math.min(3, 27 - Integer.numberOfLeadingZeros(Math.max(16, blocks))));
    }

    /** @return how long a part is, blocks */
    int size() {
        return 16 << bits;
    }

    /** @return which cells are seen from outside, in the box last taken */
    HullShell shell() {
        return shell;
    }

    /** @return the box last taken, null before the first */
    BlockRegion box() {
        return box;
    }

    /**
     * @param held whether this client has a chunk
     * @param columns the chunk columns she has blocks in, empty when that is not known
     * @param column the chunk's own
     * @return whether what is in it is known: one she has no blocks in is never sent, and is air
     */
    static boolean told(boolean held, LongSet columns, long column) {
        return held || !columns.isEmpty() && !columns.contains(column);
    }

    /** @return the part a section is in */
    long part(long section) {
        return SectionPos.asLong(SectionPos.x(section) >> bits, SectionPos.y(section) >> bits,
                SectionPos.z(section) >> bits);
    }

    /** @return the sections a part is made of */
    long[] sections(long part) {
        int size = 1 << bits;
        long[] all = new long[size * size * size];
        for (int i = 0; i < all.length; i++) {
            all[i] = SectionPos.asLong((SectionPos.x(part) << bits) + i / size / size,
                    (SectionPos.y(part) << bits) + i % size, (SectionPos.z(part) << bits) + i / size % size);
        }
        return all;
    }

    /**
     * Takes her box and some of her sections as they are now.
     *
     * @param now her box
     * @param read the sections read; one that was never read is taken as it was, or as a block where it never was
     * @return the parts to make again; one that is empty by now is among them
     */
    LongSet take(BlockRegion now, List<? extends Section> read) {
        LongOpenHashSet again = new LongOpenHashSet();
        boolean moved = !now.equals(box);
        HullShell before = shell;
        BlockRegion was = box;
        if (moved) {
            shell = new HullShell(now.max().x() - now.min().x() + 1, now.max().y() - now.min().y() + 1,
                    now.max().z() - now.min().z() + 1, true);
            box = now;
            if (before != null) {
                shell.keep(before, was.min().x() - now.min().x(), was.min().y() - now.min().y(),
                        was.min().z() - now.min().z());
                leave(now, again);
                // Those with cells the last box did not have are not known in them yet, even if those cells are air.
                known.removeAll(beyond(was, now));
            }
        }
        boolean walls = moved;
        HullShell.Seen seen = moved || before == null ? null : before.seen();
        for (Section section : read) {
            long sign = sign(section, now);
            if (!known.add(section.at()) && sign == signs.get(section.at())) {
                continue;
            }
            if (sign == 0) {
                signs.remove(section.at());
            } else {
                signs.put(section.at(), sign);
            }
            int x = SectionPos.sectionToBlockCoord(SectionPos.x(section.at()));
            int y = SectionPos.sectionToBlockCoord(SectionPos.y(section.at()));
            int z = SectionPos.sectionToBlockCoord(SectionPos.z(section.at()));
            touch(again, x - 1, y - 1, z - 1, x + 16, y + 16, z + 16);
            for (int cell = 0; cell < 4096; cell++) {
                walls |= shell.set(x + (cell & 15) - now.min().x(), y + (cell >> 8) - now.min().y(),
                        z + (cell >> 4 & 15) - now.min().z(), section.solid(cell));
            }
        }
        if (walls) {
            shell.look();
            HullShell.Cells turned = (cx, cy, cz) -> {
                int x = cx + now.min().x();
                int y = cy + now.min().y();
                int z = cz + now.min().z();
                touch(again, x - 1, y - 1, z - 1, x + 1, y + 1, z + 1);
            };
            if (seen != null) {
                shell.turned(seen, turned);
            } else if (before != null) {
                shell.turned(before, was.min().x() - now.min().x(), was.min().y() - now.min().y(),
                        was.min().z() - now.min().z(), turned);
            }
        }
        return again;
    }

    /** Forgets the sections that are wholly outside her new box: their blocks are gone. */
    private void leave(BlockRegion now, LongOpenHashSet again) {
        for (LongIterator all = signs.keySet().iterator(); all.hasNext();) {
            long at = all.nextLong();
            int x = SectionPos.sectionToBlockCoord(SectionPos.x(at));
            int y = SectionPos.sectionToBlockCoord(SectionPos.y(at));
            int z = SectionPos.sectionToBlockCoord(SectionPos.z(at));
            if (x > now.max().x() || y > now.max().y() || z > now.max().z()
                    || x + 15 < now.min().x() || y + 15 < now.min().y() || z + 15 < now.min().z()) {
                all.remove();
                touch(again, x - 1, y - 1, z - 1, x + 16, y + 16, z + 16);
            }
        }
        known.removeIf((long at) -> !touches(now, at));
    }

    /** @return whether a section was read with blocks in it: a part that has it must not be made while it is away */
    boolean holds(long section) {
        return signs.containsKey(section);
    }

    private static boolean touches(BlockRegion box, long section) {
        int x = SectionPos.sectionToBlockCoord(SectionPos.x(section));
        int y = SectionPos.sectionToBlockCoord(SectionPos.y(section));
        int z = SectionPos.sectionToBlockCoord(SectionPos.z(section));
        return x <= box.max().x() && y <= box.max().y() && z <= box.max().z() && x + 15 >= box.min().x()
                && y + 15 >= box.min().y() && z + 15 >= box.min().z();
    }

    private void touch(LongOpenHashSet again, int x0, int y0, int z0, int x1, int y1, int z1) {
        int by = 4 + bits;
        for (int x = x0 >> by; x <= x1 >> by; x++) {
            for (int y = y0 >> by; y <= y1 >> by; y++) {
                for (int z = z0 >> by; z <= z1 >> by; z++) {
                    again.add(SectionPos.asLong(x, y, z));
                }
            }
        }
    }

    /** @return a number for what a section holds inside her box, 0 for nothing but air */
    private static long sign(Section section, BlockRegion box) {
        int x0 = SectionPos.sectionToBlockCoord(SectionPos.x(section.at()));
        int y0 = SectionPos.sectionToBlockCoord(SectionPos.y(section.at()));
        int z0 = SectionPos.sectionToBlockCoord(SectionPos.z(section.at()));
        long sum = 0;
        for (int cell = 0; cell < 4096; cell++) {
            int block = section.block(cell);
            if (block != 0 && within(box, x0 + (cell & 15), y0 + (cell >> 8), z0 + (cell >> 4 & 15))) {
                long mixed = ((long) block << 12 | cell) * 0x9E3779B97F4A7C15L;
                mixed = (mixed ^ mixed >>> 32) * 0xD6E8FEB86659FD93L;
                sum += mixed ^ mixed >>> 32;
            }
        }
        return sum;
    }

    static boolean within(BlockRegion box, int x, int y, int z) {
        return x >= box.min().x() && y >= box.min().y() && z >= box.min().z()
                && x <= box.max().x() && y <= box.max().y() && z <= box.max().z();
    }

    /**
     * @param was the box last read, null when none was
     * @param now her box
     * @return the sections of her box that hold cells the last one did not have: they are to be read again
     */
    static LongSet beyond(BlockRegion was, BlockRegion now) {
        LongOpenHashSet all = new LongOpenHashSet();
        for (int x = now.min().x() >> 4; x <= now.max().x() >> 4; x++) {
            for (int y = now.min().y() >> 4; y <= now.max().y() >> 4; y++) {
                for (int z = now.min().z() >> 4; z <= now.max().z() >> 4; z++) {
                    boolean had = was != null
                            && within(was, Math.max(x << 4, now.min().x()), Math.max(y << 4, now.min().y()),
                                    Math.max(z << 4, now.min().z()))
                            && within(was, Math.min((x << 4) + 15, now.max().x()),
                                    Math.min((y << 4) + 15, now.max().y()), Math.min((z << 4) + 15, now.max().z()));
                    if (!had) {
                        all.add(SectionPos.asLong(x, y, z));
                    }
                }
            }
        }
        return all;
    }
}
