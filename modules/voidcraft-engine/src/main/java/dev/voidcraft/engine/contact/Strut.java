package dev.voidcraft.engine.contact;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;

/**
 * A cell that gives way at a steady push before it is crushed: a landing foot or a landing pad. Going down, the work
 * becomes heat. Coming back it pushes no harder than its share of her weight and no faster than its return speed. It is
 * not used by the solver yet.
 *
 * @param toward      the way the foot points
 * @param give        how far it gives way, in blocks, at most a half
 * @param push        newtons while it gives way
 * @param returnSpeed the most it comes back with, in metres a second
 */
public record Strut(BlockCell cell, BlockFacing toward, double give, double push, double returnSpeed) {

    public Strut {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(toward, "toward");
        if (!(give >= 0.0 && give <= 0.5) || !(push >= 0.0) || !(returnSpeed >= 0.0)) {
            throw new IllegalArgumentException("a foot that gives " + give + " blocks at " + push + " N");
        }
    }
}
