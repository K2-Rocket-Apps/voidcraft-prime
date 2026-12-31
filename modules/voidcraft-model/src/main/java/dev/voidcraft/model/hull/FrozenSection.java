package dev.voidcraft.model.hull;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Immutable 16 by 16 by 16 snapshot. Cells are in y, z, x order. Light holds two packed nibbles. */
public final class FrozenSection {

    public static final int CELLS = 4096;
    public static final int SECTIONS = 1 << 21;

    private final int number;
    private final int version;
    private final int[] palette;
    private final byte[] small;
    private final short[] wide;
    private final byte[] light;
    private final Map<Integer, Byte> looks;
    private final int hash;

    /** The plain block, one of the 21 looks, or the extended look marker. */
    public static boolean validLook(byte value) {
        return Byte.toUnsignedInt(value) <= 21 || value == (byte) 255;
    }

    /** State IDs are registry numbers for this session. The package on disk uses names. */
    public FrozenSection(int number, int version, int[] states, byte[] light, Map<Integer, Byte> looks) {
        if (number < 0 || number >= SECTIONS || version < 0 || states.length != CELLS || light.length != CELLS) {
            throw new IllegalArgumentException("invalid ship section");
        }
        this.number = number;
        this.version = version;
        this.light = light.clone();
        TreeMap<Integer, Byte> sparse = new TreeMap<>();
        looks.forEach((cell, look) -> {
            if (cell < 0 || cell >= CELLS || !validLook(look)) {
                throw new IllegalArgumentException("invalid appearance cell");
            }
            if (look != 0) {
                sparse.put(cell, look);
            }
        });
        this.looks = Map.copyOf(sparse);

        // First occurrence determines the palette. Nothing retained points into the builder.
        Map<Integer, Integer> ids = new LinkedHashMap<>();
        byte[] bytes = new byte[CELLS];
        short[] shorts = null;
        int content = 1;
        for (int i = 0; i < CELLS; i++) {
            int state = states[i];
            if (state < 0) {
                throw new IllegalArgumentException("invalid state id");
            }
            content = 31 * content + state;
            int index = ids.computeIfAbsent(state, ignored -> ids.size());
            if (index > 255 && shorts == null) {
                shorts = new short[CELLS];
                for (int j = 0; j < i; j++) {
                    shorts[j] = (short) Byte.toUnsignedInt(bytes[j]);
                }
            }
            if (shorts == null) {
                bytes[i] = (byte) index;
            } else {
                shorts[i] = (short) index;
            }
        }
        this.palette = ids.keySet().stream().mapToInt(Integer::intValue).toArray();
        this.small = shorts == null ? bytes : null;
        this.wide = shorts;
        int h = Objects.hash(number, version, content, Arrays.hashCode(this.light));
        for (var entry : sparse.entrySet()) {
            h = 31 * (31 * h + entry.getKey()) + entry.getValue();
        }
        this.hash = h;
    }

    public int number() {
        return number;
    }

    public int version() {
        return version;
    }

    public int stateId(int cell) {
        return palette[index(cell)];
    }

    public int light(int cell) {
        return Byte.toUnsignedInt(light[cell]);
    }

    public byte look(int cell) {
        Objects.checkIndex(cell, CELLS);
        return looks.getOrDefault(cell, (byte) 0);
    }

    int index(int cell) {
        return small != null ? Byte.toUnsignedInt(small[cell]) : wide[cell];
    }

    int paletteSize() {
        return palette.length;
    }

    int state(int index) {
        return palette[index];
    }

    Map<Integer, Byte> looks() {
        return looks;
    }

    @Override
    public boolean equals(Object other) {
        return other == this || other instanceof FrozenSection s && hash == s.hash && number == s.number
                && version == s.version && Arrays.equals(palette, s.palette) && Arrays.equals(small, s.small)
                && Arrays.equals(wide, s.wide) && Arrays.equals(light, s.light) && looks.equals(s.looks);
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
