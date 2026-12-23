package dev.voidcraft.engine.body;

import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;
import java.util.Optional;

/**
 * How far a cell is crushed and from which side. It is told in quarters of a block, so that it can be drawn and sent.
 * It is not the same number as wear: a phaser can wear a cell without moving any of its faces.
 *
 * @param face     the face of the cell that was pushed in; empty while nothing is pushed in
 * @param quarters how many quarters of the block are gone, 0 to 4
 */
public record CellDepth(Optional<BlockFacing> face, int quarters) {

    /** A cell nothing has pushed in. */
    public static final CellDepth NONE = new CellDepth(Optional.empty(), 0);

    public CellDepth {
        Objects.requireNonNull(face, "face");
        if (quarters < 0 || quarters > 4) {
            throw new IllegalArgumentException("a cell is pushed in by 0 to 4 quarters, got " + quarters);
        }
        if (face.isPresent() != quarters > 0) {
            throw new IllegalArgumentException("a face and a depth come together, got " + face + " and " + quarters);
        }
    }

    /** One face pushed in by some quarters of a block. */
    public static CellDepth of(BlockFacing face, int quarters) {
        return quarters == 0 ? NONE : new CellDepth(Optional.of(face), quarters);
    }

    /** The share of the block that is gone, 0 to 1. */
    public double blocks() {
        return quarters / 4.0;
    }

    /** Both numbers in one: the face's place in {@link BlockFacing} times eight, and the quarters. 0 is no depth. */
    public byte packed() {
        return face.map(side -> (byte) (side.ordinal() << 3 | quarters)).orElse((byte) 0);
    }

    /** Undoes {@link #packed()}. */
    public static CellDepth unpacked(byte packed) {
        return packed == 0 ? NONE : of(BlockFacing.values()[packed >> 3], packed & 7);
    }
}
