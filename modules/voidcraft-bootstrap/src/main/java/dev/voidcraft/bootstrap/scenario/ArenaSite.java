package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;

/**
 * Where an arena was placed: its origin column and the pad layer every ship is built on.
 *
 * @param dimension the dimension
 * @param originX the arena origin's x
 * @param padY the y of the pad layer; plates are built on {@code padY + 1}
 * @param originZ the arena origin's z
 * @param plan the room it was surveyed for
 */
public record ArenaSite(DimensionKey dimension, int originX, int padY, int originZ, ArenaPlan plan) {

    public ArenaSite {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(plan, "plan");
    }

    /**
     * A world cell given relative to the origin, with {@code dy} measured from the pad layer.
     *
     * @param dx x offset
     * @param dy y offset from the pad layer
     * @param dz z offset
     * @return the world cell
     */
    public BlockCell cell(int dx, int dy, int dz) {
        return new BlockCell(originX + dx, padY + dy, originZ + dz);
    }

    /** @return the whole surveyed volume, pad layer included */
    public BlockRegion volume() {
        return BlockRegion.between(
                cell(plan.minDx(), 0, plan.minDz()), cell(plan.maxDx(), plan.height(), plan.maxDz()));
    }

    @Override
    public String toString() {
        return "x=" + originX + " y=" + (padY + 1) + " z=" + originZ;
    }
}
