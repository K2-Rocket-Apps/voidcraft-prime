package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Collections;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What a ship's blocks were when {@link ShipScan} read them: its occupied 16-cube sections, each as the palette and
 * indices the Ship API answered, and the tight box round the blocks in them.
 *
 * <p>Sections, not cells. A million-block hull is a few thousand sections of a few kilobytes each; the same hull as a
 * map of cells would be larger than the ship's own chunk storage, which is what {@link HullSource} exists to avoid.
 * Everything is in the source ship's own ship-local coordinates; {@link CopiedHull} is what puts them somewhere else.
 */
final class ShipSnapshot {

    private final TreeMap<HullSource.SectionKey, BlockSection> sections = new TreeMap<>();
    private long blocks;
    private boolean any;
    private int minX;
    private int minY;
    private int minZ;
    private int maxX;
    private int maxY;
    private int maxZ;

    /**
     * Keeps one section the Ship API answered, if it holds a block.
     *
     * @param section the section
     */
    void add(BlockSection section) {
        Objects.requireNonNull(section, "section");
        if (section.isEmpty()) {
            return;
        }
        long counted = 0;
        for (int dx = 0; dx < BlockSection.EDGE; dx++) {
            for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                    if (section.entry(dx, dy, dz).isAir()) {
                        continue;
                    }
                    counted++;
                    int x = section.min().x() + dx;
                    int y = section.min().y() + dy;
                    int z = section.min().z() + dz;
                    if (!any) {
                        minX = maxX = x;
                        minY = maxY = y;
                        minZ = maxZ = z;
                        any = true;
                    } else {
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        minZ = Math.min(minZ, z);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                        maxZ = Math.max(maxZ, z);
                    }
                }
            }
        }
        if (counted == 0) {
            return;
        }
        sections.put(HullSource.SectionKey.containing(section.min().x(), section.min().y(), section.min().z()),
                section);
        blocks += counted;
    }

    /** @return how many blocks the sections hold */
    long blockCount() {
        return blocks;
    }

    /** @return how many sections hold a block */
    int sectionCount() {
        return sections.size();
    }

    /** @return true when the ship held no block at all */
    boolean isEmpty() {
        return !any;
    }

    /** @return the smallest box holding every block, empty for an empty ship */
    Optional<BlockRegion> bounds() {
        return any
                ? Optional.of(BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)))
                : Optional.empty();
    }

    /** @return the occupied sections in commit order: bottom up, then along the keel, then across */
    SortedMap<HullSource.SectionKey, BlockSection> sections() {
        return Collections.unmodifiableSortedMap(sections);
    }

    /**
     * What the ship held in one cell.
     *
     * @param cell a cell in the source ship's own space
     * @return the entry; air when the cell was empty or in a section that held nothing
     */
    BlockSection.Entry entryAt(BlockCell cell) {
        BlockCell min = BlockSection.sectionMinOf(cell);
        BlockSection section = sections.get(HullSource.SectionKey.containing(min.x(), min.y(), min.z()));
        return section == null
                ? BlockSection.Entry.AIR
                : section.entry(cell.x() - min.x(), cell.y() - min.y(), cell.z() - min.z());
    }
}
