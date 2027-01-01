package dev.voidcraft.persistence.hull;

import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.hull.FrozenSection;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;

/** Ship file palettes contain names and all state properties. Numeric IDs belong only to a running level. */
public final class ShipBlocks {

    public record State(BlockTypeId type, BlockProperties properties) {
        public State {
            Objects.requireNonNull(type);
            Objects.requireNonNull(properties);
        }
    }

    public record Parts(ShipPackage.Part blocks, ShipPackage.Part looks) {
        public Parts {
            for (var part : List.of(blocks, looks)) {
                if (!part.required() || part.version() != 1) {
                    throw new IllegalArgumentException("incompatible ship section part");
                }
            }
        }
    }

    private ShipBlocks() {
    }

    /** Run on the writer with an immutable name table captured from the registry. */
    public static Parts capture(Collection<FrozenSection> sections, IntFunction<State> names) throws IOException {
        var blocks = new TreeMap<Integer, byte[]>();
        var looks = new TreeMap<Integer, byte[]>();
        for (var section : sections) {
            int number = section.number();
            if (blocks.containsKey(number)) {
                throw new IOException("duplicate block section " + number);
            }
            blocks.put(number, blocks(section, names));
            byte[] marks = looks(section);
            if (marks.length > 0) {
                looks.put(number, marks);
            }
        }
        return new Parts(ShipSections.encode(blocks), ShipSections.encode(looks));
    }

    private static byte[] blocks(FrozenSection section, IntFunction<State> names) throws IOException {
        var indices = new LinkedHashMap<Integer, Integer>();
        var cells = new int[FrozenSection.CELLS];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = indices.computeIfAbsent(section.stateId(i), ignored -> indices.size());
        }
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(section.version());
        out.writeShort(indices.size());
        var seen = new HashSet<State>();
        for (int id : indices.keySet()) {
            State state = names.apply(id);
            if (state == null || !seen.add(state)) {
                throw new IOException("ambiguous or unknown block state " + id);
            }
            out.writeUTF(state.type().namespace());
            out.writeUTF(state.type().path());
            var properties = state.properties().values();
            if (properties.size() > 65535) {
                throw new IOException("too many block properties");
            }
            out.writeShort(properties.size());
            for (var property : properties.entrySet()) {
                out.writeUTF(property.getKey());
                out.writeUTF(property.getValue());
            }
        }
        for (int index : cells) {
            if (indices.size() > 256) {
                out.writeShort(index);
            } else if (indices.size() > 1) {
                out.writeByte(index);
            }
        }
        for (int cell = 0; cell < cells.length; cell++) {
            out.writeByte(section.light(cell));
        }
        return bytes.toByteArray();
    }

    private static byte[] looks(FrozenSection section) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        for (int cell = 0; cell < FrozenSection.CELLS; cell++) {
            byte value = section.look(cell);
            if (value != 0) {
                out.writeShort(cell);
                out.writeByte(value);
            }
        }
        return bytes.toByteArray();
    }

    /** Validate named states before replacing a save, without the live registry or a second hull in memory. */
    static void verify(Parts saved) throws IOException {
        var present = new java.util.BitSet();
        saved.blocks().visitSections((number, payload, hash) -> {
            var states = new HashMap<State, Integer>();
            restore(number, payload, null, state -> states.computeIfAbsent(state, key -> states.size()));
            present.set(number);
        });
        saved.looks().visitSections((number, payload, hash) -> {
            if (!present.get(number)) {
                throw new IOException("appearance without a block section");
            }
            appearances(payload);
        });
    }

    /** The receiving registry must return a negative value for an unknown state, including unknown properties. */
    public static List<FrozenSection> restore(Parts saved, ToIntFunction<State> ids) throws IOException {
        var blocks = ShipSections.decode(saved.blocks());
        var looks = ShipSections.decode(saved.looks());
        if (!blocks.keySet().containsAll(looks.keySet())) {
            throw new IOException("appearance without a block section");
        }
        var sections = new ArrayList<FrozenSection>();
        for (var entry : blocks.entrySet()) {
            int number = entry.getKey();
            try {
                sections.add(restore(number, entry.getValue(), looks.get(number), ids));
            } catch (IllegalArgumentException invalid) {
                throw new IOException("invalid ship section " + number, invalid);
            }
        }
        return List.copyOf(sections);
    }

    private static FrozenSection restore(int number, byte[] bytes, byte[] marks, ToIntFunction<State> ids)
            throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        int version = in.readInt();
        int count = in.readUnsignedShort();
        if (version < 0 || count == 0 || count > FrozenSection.CELLS) {
            throw new IOException("bad block palette header");
        }
        int[] palette = new int[count];
        var seen = new HashSet<Integer>();
        for (int i = 0; i < count; i++) {
            var type = new BlockTypeId(in.readUTF(), in.readUTF());
            var properties = new TreeMap<String, String>();
            for (int n = in.readUnsignedShort(); n > 0; n--) {
                if (properties.put(in.readUTF(), in.readUTF()) != null) {
                    throw new IOException("duplicate property on " + type);
                }
            }
            var state = new State(type, BlockProperties.of(properties));
            int id = ids.applyAsInt(state);
            if (id < 0 || !seen.add(id)) {
                throw new IOException("missing or ambiguous block state " + state);
            }
            palette[i] = id;
        }
        int[] cells = new int[FrozenSection.CELLS];
        int next = 0;
        for (int i = 0; i < cells.length; i++) {
            int index = count == 1 ? 0 : count > 256 ? in.readUnsignedShort() : in.readUnsignedByte();
            if (index > next || index >= count) {
                throw new IOException("invalid saved palette index");
            }
            if (index == next) {
                next++;
            }
            cells[i] = palette[index];
        }
        byte[] light = new byte[cells.length];
        in.readFully(light);
        if (next != count || in.read() != -1) {
            throw new IOException("unreferenced block state or trailing data");
        }
        return new FrozenSection(number, version, cells, light, appearances(marks));
    }

    private static Map<Integer, Byte> appearances(byte[] marks) throws IOException {
        if (marks == null) {
            return Map.of();
        }
        if (marks.length == 0 || marks.length > 3 * FrozenSection.CELLS || marks.length % 3 != 0) {
            throw new IOException("invalid ship appearance length");
        }
        var in = new DataInputStream(new ByteArrayInputStream(marks));
        var found = new HashMap<Integer, Byte>();
        int previous = -1;
        while (in.available() > 0) {
            int cell = in.readUnsignedShort();
            byte look = in.readByte();
            if (cell <= previous || cell >= FrozenSection.CELLS || look == 0 || !FrozenSection.validLook(look)) {
                throw new IOException("invalid ship appearance");
            }
            previous = cell;
            found.put(cell, look);
        }
        return found;
    }
}
