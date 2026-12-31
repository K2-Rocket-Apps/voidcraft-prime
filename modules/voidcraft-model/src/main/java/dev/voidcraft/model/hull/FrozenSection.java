package dev.voidcraft.model.hull;

import java.util.Map;

/** A complete 16 by 16 by 16 snapshot in y, z, x order. */
public final class FrozenSection {

    public static final int CELLS = 4096;
    public static final int SECTIONS = 1 << 21;

    public FrozenSection(int number, int version, int[] states, byte[] light, Map<Integer, Byte> looks) {
    }

    public int number() { return 0; }
    public int version() { return 0; }
    public int stateId(int cell) { return 0; }
    public int light(int cell) { return 0; }
    public byte look(int cell) { return 0; }
}
