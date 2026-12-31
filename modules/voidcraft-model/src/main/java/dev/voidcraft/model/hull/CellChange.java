package dev.voidcraft.model.hull;

/** One ordered edit in a tick. Step zero is the tick boundary. Steps one through three belong to the solver. */
public record CellChange(int section, short cell, byte step, int stateId, byte look, byte cause) {

    public CellChange {
        if (section < 0 || section >= FrozenSection.SECTIONS || cell < 0 || cell >= FrozenSection.CELLS
                || stateId < 0 || step < 0 || step > 3 || Byte.toUnsignedInt(look) > 21 && look != (byte) 255) {
            throw new IllegalArgumentException("invalid ship cell change");
        }
    }
}
