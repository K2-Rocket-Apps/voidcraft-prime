package dev.voidcraft.model.content;

import java.util.List;

/**
 * What realizing an object asks of the world (ADR-0109 D7), the one port between the pure placer and a
 * running server.
 *
 * <p>It lives in the model because the platform implements it and the domain calls it, and the model is
 * the one module both may see. Every method is about one chunk or one cell and none may block: nothing may
 * load or generate a chunk synchronously, because a placer that stalls the tick on a chunk read is the failure
 * D7 exists to prevent.
 *
 * <p>Thread ownership: the server game thread.
 */
public interface RealizationWorld {

    /**
     * @param chunkX a chunk's {@code x}
     * @param chunkZ a chunk's {@code z}
     * @return whether the chunk is loaded now, so that a cell in it can be read and written without loading it
     */
    boolean isResident(int chunkX, int chunkZ);

    /**
     * @param x the cell's {@code x}
     * @param y the cell's {@code y}
     * @param z the cell's {@code z}
     * @return whether the cell is loaded air, so that {@link #placeIfAir} would write it: false when it holds any
     *     block, is outside the build height, or is in a chunk that is not resident. A cell that is not air is never
     *     written, so nothing about it needs protecting from a block.
     */
    boolean isAir(int x, int y, int z);

    /**
     * Write a block if, and only if, the cell holds air. It never overwrites anything, which is what lets a
     * restart in the middle of a realization resume without erasing what a player built.
     *
     * @param x the cell's {@code x}
     * @param y the cell's {@code y}, inside the build slab
     * @param z the cell's {@code z}
     * @param material what to place
     * @return true when the block was written, false when the cell was not air
     */
    boolean placeIfAir(int x, int y, int z, SpaceMaterial material);

    /**
     * Fill the chest the placer has just written at a cell.
     *
     * @param x the chest's {@code x}
     * @param y the chest's {@code y}
     * @param z the chest's {@code z}
     * @param stacks what it holds
     */
    void fillLoot(int x, int y, int z, List<LootStack> stacks);

    /**
     * @param x the cell's {@code x}
     * @param y the cell's {@code y}
     * @param z the cell's {@code z}
     * @param material a material
     * @return whether the block in the cell is the one that material places; false in a chunk that is not
     *     resident
     */
    boolean isMaterial(int x, int y, int z, SpaceMaterial material);

    /**
     * Keep a chunk resident for a while longer. The ticket it takes lapses on its own a few seconds later, so
     * releasing a chunk means ceasing to call this, and nothing is persisted that a crash could leak.
     *
     * @param chunkX a chunk's {@code x}
     * @param chunkZ a chunk's {@code z}
     */
    void keepResident(int chunkX, int chunkZ);

    /**
     * @param band a generation's band
     * @return whether the dimension this world is in can hold every block of the band, so a realization placed in
     *     it can be written; false means nothing may be placed (ADR-0113 D3)
     */
    boolean holdsBand(SlabBand band);
}
