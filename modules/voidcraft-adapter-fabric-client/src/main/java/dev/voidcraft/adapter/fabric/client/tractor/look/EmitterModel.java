package dev.voidcraft.adapter.fabric.client.tractor.look;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/**
 * An emitter's model as {@code tools/tractor/bake_emitter.py} packs it: its parts at rest, one emitter wide, each in
 * three levels of detail. Pure.
 *
 * @param materials what its corners are made of
 * @param parts each part's levels by its name, the finest first
 */
record EmitterModel(List<Material> materials, Map<String, Mesh[]> parts) {

    private static final int MAGIC = 0x56434531;
    private static final int LEVELS = 3;
    private static final float PLACE = 1.0f / 16384.0f;

    /**
     * @param colour its own colour, linear, red green blue
     * @param metal 0 paint to 1 metal
     * @param rough 0 mirror to 1 chalk
     * @param light what it gives off, linear, red green blue
     * @param takesColour whether that light is the beam's colour of the moment
     */
    record Material(float[] colour, float metal, float rough, float[] light, boolean takesColour) {
    }

    /** One part at one level: three numbers a corner for place and normal, one for its material. */
    record Mesh(float[] places, float[] normals, byte[] materials, int[] indices) {

        /** @return the corners of those triangles that are made of some materials, three each */
        int[] only(IntPredicate material) {
            return IntStream.range(0, indices.length)
                    .filter(i -> material.test(materials[indices[i]])).map(i -> indices[i]).toArray();
        }
    }

    static EmitterModel read(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(stream));
        if (in.readInt() != MAGIC) {
            throw new IOException("not a baked emitter");
        }
        List<Material> materials = new ArrayList<>();
        for (int i = in.readUnsignedByte(); i > 0; i--) {
            materials.add(new Material(three(in), in.readFloat(), in.readFloat(), three(in), in.readBoolean()));
        }
        Map<String, Mesh[]> parts = new LinkedHashMap<>();
        for (int i = in.readUnsignedByte(); i > 0; i--) {
            String name = new String(in.readNBytes(in.readUnsignedByte()), StandardCharsets.UTF_8);
            Mesh[] levels = new Mesh[LEVELS];
            for (int level = 0; level < LEVELS; level++) {
                levels[level] = mesh(in);
            }
            parts.put(name, levels);
        }
        return new EmitterModel(List.copyOf(materials), Collections.unmodifiableMap(parts));
    }

    private static Mesh mesh(DataInputStream in) throws IOException {
        int corners = in.readInt();
        if (corners < 0 || corners > 65535) {
            throw new IOException("a part of " + corners + " corners");
        }
        float[] places = new float[corners * 3];
        float[] normals = new float[corners * 3];
        byte[] materials = new byte[corners];
        for (int i = 0; i < corners; i++) {
            for (int k = 0; k < 3; k++) {
                places[i * 3 + k] = in.readShort() * PLACE;
            }
            for (int k = 0; k < 3; k++) {
                normals[i * 3 + k] = in.readByte() / 127.0f;
            }
            materials[i] = in.readByte();
        }
        int count = in.readInt();
        if (count < 0 || count % 3 != 0 || count > 1_000_000) {
            throw new IOException("a part of " + count + " indices");
        }
        int[] indices = new int[count];
        for (int i = 0; i < count; i++) {
            indices[i] = in.readUnsignedShort();
        }
        return new Mesh(places, normals, materials, indices);
    }

    private static float[] three(DataInputStream in) throws IOException {
        return new float[] {in.readFloat(), in.readFloat(), in.readFloat()};
    }
}
