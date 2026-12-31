package dev.voidcraft.model.hull;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** One network section before fragmentation into packets. The sender and receiver share state IDs. */
public final class SectionCodec {

    private SectionCodec() {
    }

    public static void write(DataOutput out, FrozenSection section) throws IOException {
        out.writeInt(section.number());
        out.writeInt(section.version());
        int count = section.paletteSize();
        out.writeShort(count);
        for (int i = 0; i < count; i++) {
            out.writeInt(section.state(i));
        }
        for (int cell = 0; cell < FrozenSection.CELLS; cell++) {
            if (count > 256) {
                out.writeShort(section.index(cell));
            } else if (count > 1) {
                out.writeByte(section.index(cell));
            }
        }
        for (int cell = 0; cell < FrozenSection.CELLS; cell++) {
            out.writeByte(section.light(cell));
        }
        out.writeShort(section.looks().size());
        for (var entry : new TreeMap<>(section.looks()).entrySet()) {
            out.writeShort(entry.getKey());
            out.writeByte(entry.getValue());
        }
    }

    public static FrozenSection read(DataInput in) throws IOException {
        int number = in.readInt();
        int version = in.readInt();
        int count = in.readUnsignedShort();
        if (number < 0 || number >= FrozenSection.SECTIONS || version < 0 || count < 1 || count > FrozenSection.CELLS) {
            throw new IOException("bad ship section header");
        }
        int[] palette = new int[count];
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < count; i++) {
            palette[i] = in.readInt();
            if (palette[i] < 0 || !seen.add(palette[i])) {
                throw new IOException("bad state palette");
            }
        }
        int[] states = new int[FrozenSection.CELLS];
        for (int i = 0; i < states.length; i++) {
            int index = count == 1 ? 0 : count <= 256 ? in.readUnsignedByte() : in.readUnsignedShort();
            if (index >= count) {
                throw new IOException("state index outside palette");
            }
            states[i] = palette[index];
        }
        byte[] light = new byte[FrozenSection.CELLS];
        in.readFully(light);
        int size = in.readUnsignedShort();
        if (size > FrozenSection.CELLS) {
            throw new IOException("too many appearances");
        }
        Map<Integer, Byte> looks = new HashMap<>();
        for (int i = 0; i < size; i++) {
            int cell = in.readUnsignedShort();
            byte look = in.readByte();
            if (cell >= FrozenSection.CELLS || look == 0 || !FrozenSection.validLook(look)
                    || looks.put(cell, look) != null) {
                throw new IOException("bad appearance entry");
            }
        }
        return new FrozenSection(number, version, states, light, looks);
    }
}
