package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;

/**
 * A pressure zone's ventilation trunk: an atmosphere vent set into the deck floor at one spot of a
 * corridor on each of a run of decks, so the zone's decks share one body of air — and its two
 * life-support units — instead of each deck being sealed off from the next by its floor. A vent passes
 * gas permanently (ADR-0034's seal table) and is a block a player walks over like any floor.
 */
final class VentColumn implements CoscoFeature {

    private final int x;
    private final int z;
    private final List<Integer> floors;
    private final BlockRegion box;

    /**
     * A trunk.
     *
     * @param x its cells' x
     * @param z its cells' z
     * @param floors the deck floors a vent replaces, lowest first; each joins the deck below it to the
     *     deck above
     */
    VentColumn(int x, int z, List<Integer> floors) {
        if (floors.isEmpty()) {
            throw new IllegalArgumentException("a trunk vents at least one floor");
        }
        this.x = x;
        this.z = z;
        this.floors = List.copyOf(floors);
        this.box = BlockRegion.between(new BlockCell(x, this.floors.get(0), z),
                new BlockCell(x, this.floors.get(this.floors.size() - 1), z));
    }

    /** @return the vented floors, lowest first */
    List<Integer> floors() {
        return floors;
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
        if (!c.meets(box)) {
            return;
        }
        for (int floor : floors) {
            if (c.contains(x, floor, z)) {
                c.setInterior(x, floor, z, CoscoBlocks.Block.VENT);
            }
        }
    }
}
