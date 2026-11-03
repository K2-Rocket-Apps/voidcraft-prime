package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A {@link ShipSnapshot} as a {@link HullSource}, so a copied ship is streamed into her new shipyard by the build every
 * other hull takes ({@link ScenarioBuild#streamedShip}): a section at a time, in keel-up order, within the per-tick
 * mutation budget, discovery authoring her components from the blocks as it would for a ship a player built.
 *
 * <p>Hull coordinates are the source ship's own, less a fixed {@link #anchor()}. The anchor is a multiple of 16 on
 * every axis, so the source's sections are the hull's sections, merely renumbered, and {@link #fillSection} reads
 * exactly one stored section. The anchor sits under the middle of the ship on x and z and at the section holding her
 * lowest block on y, so the hull is centred on the plate she is built on; {@link #rise()} is how far above that
 * section's floor her lowest block is, which the build subtracts from the hull origin so the lowest block rests
 * on the plate's layer rather than up to fifteen blocks above it.
 *
 * <p>Each block is placed with its type, its facing and the state properties {@link CopiedBlockState} says to carry.
 * Nothing else of the source goes with it: not a component, an inventory, a block entity's contents or a station.
 */
final class CopiedHull implements HullSource {

    private ShipSnapshot snapshot;
    private final BlockCell anchor;
    private final int rise;
    private final BlockRegion bounds;
    private final List<SectionKey> sections;

    /**
     * @param snapshot a finished scan of the source ship, holding at least one block
     */
    CopiedHull(ShipSnapshot snapshot) {
        this(snapshot, 0);
    }

    /**
     * @param snapshot a finished scan of the source ship, holding at least one block
     * @param clearance blocks either side of the hull origin, on x and z, that {@link #bounds()} must also cover: the
     *     plate the hull is built on lies there, and the build keeps loaded only the chunks inside the bounds (plus a
     *     margin), so a narrow hull far off its plate would otherwise leave the plate's edge unloaded when it is
     *     cleared
     */
    CopiedHull(ShipSnapshot snapshot, int clearance) {
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        BlockRegion tight = snapshot.bounds().orElseThrow(() -> new IllegalArgumentException("nothing to copy"));
        this.anchor = new BlockCell(
                Math.floorDiv((tight.min().x() + tight.max().x()) / 2, BlockSection.EDGE) * BlockSection.EDGE,
                Math.floorDiv(tight.min().y(), BlockSection.EDGE) * BlockSection.EDGE,
                Math.floorDiv((tight.min().z() + tight.max().z()) / 2, BlockSection.EDGE) * BlockSection.EDGE);
        this.rise = tight.min().y() - anchor.y();
        BlockCell low = hullCell(tight.min());
        BlockCell high = hullCell(tight.max());
        this.bounds = clearance <= 0 ? BlockRegion.between(low, high) : BlockRegion.between(
                new BlockCell(Math.min(low.x(), -clearance), low.y(), Math.min(low.z(), -clearance)),
                new BlockCell(Math.max(high.x(), clearance), high.y(), Math.max(high.z(), clearance)));
        int sx = anchor.x() / BlockSection.EDGE;
        int sy = anchor.y() / BlockSection.EDGE;
        int sz = anchor.z() / BlockSection.EDGE;
        List<SectionKey> keys = new ArrayList<>(snapshot.sections().size());
        for (SectionKey key : snapshot.sections().keySet()) {
            keys.add(new SectionKey(key.x() - sx, key.y() - sy, key.z() - sz));
        }
        this.sections = List.copyOf(keys);
    }

    /**
     * Lets go of the blocks, once the hull has been built: it would otherwise hold the whole snapshot for as long as
     * the copy stands, through the streamed build's reference to its source. The sections, bounds and anchor stay; a
     * section asked for afterwards is empty.
     */
    void forget() {
        snapshot = new ShipSnapshot();
    }

    /** @return the source cell that is this hull's origin */
    BlockCell anchor() {
        return anchor;
    }

    /** @return how many blocks above the hull's bottom section her lowest block is */
    int rise() {
        return rise;
    }

    /**
     * A source cell as a hull cell.
     *
     * @param source a cell of the source ship
     * @return the same cell relative to the hull origin
     */
    BlockCell hullCell(BlockCell source) {
        return new BlockCell(source.x() - anchor.x(), source.y() - anchor.y(), source.z() - anchor.z());
    }

    /**
     * A hull cell as a source cell.
     *
     * @param hull a cell relative to the hull origin
     * @return the cell of the source ship it was read from
     */
    BlockCell sourceCell(BlockCell hull) {
        return new BlockCell(hull.x() + anchor.x(), hull.y() + anchor.y(), hull.z() + anchor.z());
    }

    /**
     * Whether the source ship held a block where a hull cell is.
     *
     * @param hull a cell relative to the hull origin
     * @return true when the copy places a block there
     */
    boolean places(BlockCell hull) {
        return !snapshot.entryAt(sourceCell(hull)).isAir();
    }

    @Override
    public BlockRegion bounds() {
        return bounds;
    }

    @Override
    public List<SectionKey> sections() {
        return sections;
    }

    @Override
    public void fillSection(SectionKey section, Sink sink) {
        Objects.requireNonNull(section, "section");
        Objects.requireNonNull(sink, "sink");
        BlockSection stored = snapshot.sections().get(new SectionKey(section.x() + anchor.x() / BlockSection.EDGE,
                section.y() + anchor.y() / BlockSection.EDGE, section.z() + anchor.z() / BlockSection.EDGE));
        if (stored == null) {
            return;
        }
        // Each palette entry is decided once: a section holds a handful of distinct blocks and 4,096 cells.
        Map<Integer, BlockProperties> carried = new java.util.HashMap<>();
        for (int dx = 0; dx < BlockSection.EDGE; dx++) {
            for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                    int index = stored.paletteIndex(dx, dy, dz);
                    BlockSection.Entry entry = stored.palette().get(index);
                    if (entry.isAir() || CopiedBlockState.notCopied(entry.type())) {
                        continue;
                    }
                    BlockProperties properties = carried.computeIfAbsent(index,
                            ignored -> CopiedBlockState.carried(entry.type(), entry.properties()));
                    sink.place(stored.min().x() + dx - anchor.x(), stored.min().y() + dy - anchor.y(),
                            stored.min().z() + dz - anchor.z(), entry.type(), entry.facing(), properties);
                }
            }
        }
    }

    @Override
    public long blockCount() {
        return snapshot.blockCount();
    }
}
