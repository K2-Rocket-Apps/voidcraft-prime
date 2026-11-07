package dev.voidcraft.model.transporter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A contact's appearance shell (ADR-0154 D3, plan section 6.6): the flood-filled exterior of a hull the operator is
 * entitled to see at BETTER or DEEP, one material a cell, and its orientation at DEEP while a lock is held. Nothing
 * inside the hull is in it. Sent on {@code voidcraft:hull_appearance} as {@link #chunks} of its {@link #encode}d form.
 * Her orientation, which changes every tick, is not in it: the console view carries it as an attitude, and only at
 * DEEP while a lock is held.
 *
 * @param target the contact's ship, by the key the console view names it with
 * @param revision which scan of her this is, from 1
 * @param deep whether it is the DEEP shell (allow-listed block ids, up to {@link #MAX_DEEP} cells a side) rather than
 *     the BETTER one (classes only, up to {@link #MAX_BETTER})
 * @param originX her block extent's lowest x in her model space, where cell 0 starts, so the console's life-sign
 *     tracks (in her model space) land on the cells drawn
 * @param originY its y
 * @param originZ its z
 * @param sizeX cells along her x
 * @param sizeY cells along her y
 * @param sizeZ cells along her z
 * @param cellSize blocks on a side of one cell
 * @param palette what each material index names, at most {@link #MAX_PALETTE}
 * @param cells one byte a cell, x-major then y then z: 0 empty, else a palette index plus one
 */
public record HullAppearanceShell(long target, long revision, boolean deep, int originX, int originY, int originZ,
        int sizeX, int sizeY, int sizeZ, float cellSize, List<Material> palette, byte[] cells) {

    /** The wire version. */
    public static final int VERSION = 1;

    /**
     * @param target the contact's ship
     * @param revision which scan
     * @param deep whether it is the DEEP shell
     * @param sizeX cells along x
     * @param sizeY cells along y
     * @param sizeZ cells along z
     * @param cellSize blocks a cell
     * @param palette the materials
     * @param cells the cells
     * @return a shell whose cell 0 is at her model origin
     */
    public static HullAppearanceShell atOrigin(long target, long revision, boolean deep, int sizeX, int sizeY,
            int sizeZ, float cellSize, List<Material> palette, byte[] cells) {
        return new HullAppearanceShell(target, revision, deep, 0, 0, 0, sizeX, sizeY, sizeZ, cellSize, palette,
                cells);
    }
    /** A BETTER shell's longest side, cells. */
    public static final int MAX_BETTER = 64;
    /** A DEEP shell's longest side, cells. */
    public static final int MAX_DEEP = 256;
    /** The most materials one shell names. */
    public static final int MAX_PALETTE = 255;
    /** The most bytes one chunk carries. */
    public static final int CHUNK_BYTES = 16_384;
    /** The most chunks one shell is split into, and so its largest encoded size. */
    public static final int MAX_CHUNKS = 64;

    /**
     * What a material index names.
     *
     * @param material its class
     * @param block its block id, only at DEEP and only for an allow-listed class
     */
    public record Material(AppearanceMaterial material, Optional<String> block) {

        public Material {
            Objects.requireNonNull(material, "material");
            Objects.requireNonNull(block, "block");
            if (block.isPresent() && (!material.allowListed() || block.get().length() > 96)) {
                throw new IllegalArgumentException("only an allow-listed class names its block, in 96 characters");
            }
        }
    }

    /**
     * One part of a shell's encoded form.
     *
     * @param target the contact's ship
     * @param revision the shell's revision
     * @param deep whether it is the DEEP shell
     * @param index which part, from 0
     * @param count how many parts the shell has
     * @param bytes this part's bytes, at most {@link #CHUNK_BYTES}
     */
    public record Chunk(long target, long revision, boolean deep, int index, int count, byte[] bytes) {

        public Chunk {
            Objects.requireNonNull(bytes, "bytes");
            if (count < 1 || count > MAX_CHUNKS || index < 0 || index >= count || bytes.length > CHUNK_BYTES) {
                throw new IllegalArgumentException("chunk " + index + " of " + count + ", " + bytes.length + " bytes");
            }
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        /** @return the chunk's wire form */
        public byte[] encode() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (DataOutputStream data = new DataOutputStream(out)) {
                data.writeByte(VERSION);
                data.writeLong(target);
                data.writeLong(revision);
                data.writeBoolean(deep);
                data.writeByte(index);
                data.writeByte(count);
                data.writeShort(bytes.length);
                data.write(bytes);
            } catch (IOException impossible) {
                throw new UncheckedIOException(impossible);
            }
            return out.toByteArray();
        }

        /**
         * @param wire a chunk's wire form
         * @return the chunk
         * @throws IllegalArgumentException when it is not one
         */
        public static Chunk decode(byte[] wire) {
            Objects.requireNonNull(wire, "wire");
            if (wire.length > CHUNK_BYTES + 32) {
                throw new IllegalArgumentException("an appearance chunk is at most " + (CHUNK_BYTES + 32) + " bytes");
            }
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(wire))) {
                if (in.readByte() != VERSION) {
                    throw new IllegalArgumentException("unknown appearance chunk version");
                }
                long target = in.readLong();
                long revision = in.readLong();
                boolean deep = in.readBoolean();
                int index = in.readUnsignedByte();
                int count = in.readUnsignedByte();
                int length = in.readUnsignedShort();
                byte[] bytes = in.readNBytes(length);
                if (bytes.length != length || in.available() != 0) {
                    throw new IllegalArgumentException("a malformed appearance chunk");
                }
                return new Chunk(target, revision, deep, index, count, bytes);
            } catch (IOException truncated) {
                throw new IllegalArgumentException("truncated appearance chunk", truncated);
            }
        }
    }

    public HullAppearanceShell {
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(cells, "cells");
        int longest = deep ? MAX_DEEP : MAX_BETTER;
        if (sizeX < 1 || sizeY < 1 || sizeZ < 1 || sizeX > longest || sizeY > longest || sizeZ > longest) {
            throw new IllegalArgumentException("a shell is 1 to " + longest + " cells a side: " + sizeX + ", " + sizeY
                    + ", " + sizeZ);
        }
        if (!(cellSize > 0) || !Float.isFinite(cellSize)) {
            throw new IllegalArgumentException("cell size must be positive");
        }
        if (cells.length != sizeX * sizeY * sizeZ || palette.size() > MAX_PALETTE) {
            throw new IllegalArgumentException("cells and palette do not fit the grid");
        }
        palette = List.copyOf(palette);
        for (Material material : palette) {
            if (material.block().isPresent() && !deep) {
                throw new IllegalArgumentException("a BETTER shell names no block");
            }
        }
        for (byte cell : cells) {
            if ((cell & 0xFF) > palette.size()) {
                throw new IllegalArgumentException("a cell names a material the palette does not have");
            }
        }
        cells = cells.clone();
    }

    @Override
    public byte[] cells() {
        return cells.clone();
    }

    /**
     * @param x a cell
     * @param y a cell
     * @param z a cell
     * @return its material, empty for an empty cell
     */
    public Optional<Material> at(int x, int y, int z) {
        int value = cells[(x * sizeY + y) * sizeZ + z] & 0xFF;
        return value == 0 ? Optional.empty() : Optional.of(palette.get(value - 1));
    }

    /** @return how many cells are filled */
    public int filled() {
        int filled = 0;
        for (byte cell : cells) {
            filled += cell != 0 ? 1 : 0;
        }
        return filled;
    }

    /** @return the shell's bytes: its header, its palette and its cells run-length coded */
    public byte[] encode() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DataOutputStream data = new DataOutputStream(out)) {
            data.writeByte(VERSION);
            data.writeLong(target);
            data.writeLong(revision);
            data.writeBoolean(deep);
            data.writeInt(originX);
            data.writeInt(originY);
            data.writeInt(originZ);
            data.writeShort(sizeX);
            data.writeShort(sizeY);
            data.writeShort(sizeZ);
            data.writeFloat(cellSize);
            data.writeByte(palette.size());
            for (Material material : palette) {
                data.writeByte(material.material().ordinal());
                data.writeBoolean(material.block().isPresent());
                if (material.block().isPresent()) {
                    data.writeUTF(material.block().get());
                }
            }
            int at = 0;
            while (at < cells.length) {
                byte value = cells[at];
                int run = 1;
                while (at + run < cells.length && cells[at + run] == value) {
                    run++;
                }
                data.writeByte(value);
                writeVarInt(data, run);
                at += run;
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return out.toByteArray();
    }

    /**
     * @param bytes a shell's {@link #encode}d form
     * @return the shell
     * @throws IllegalArgumentException when they are not one
     */
    public static HullAppearanceShell decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > CHUNK_BYTES * MAX_CHUNKS) {
            throw new IllegalArgumentException("a shell is at most " + CHUNK_BYTES * MAX_CHUNKS + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readByte() != VERSION) {
                throw new IllegalArgumentException("unknown appearance shell version");
            }
            long target = in.readLong();
            long revision = in.readLong();
            boolean deep = in.readBoolean();
            int originX = in.readInt();
            int originY = in.readInt();
            int originZ = in.readInt();
            int sizeX = in.readUnsignedShort();
            int sizeY = in.readUnsignedShort();
            int sizeZ = in.readUnsignedShort();
            int longest = deep ? MAX_DEEP : MAX_BETTER;
            if (sizeX < 1 || sizeY < 1 || sizeZ < 1 || sizeX > longest || sizeY > longest || sizeZ > longest) {
                throw new IllegalArgumentException("shell size out of range");
            }
            float cellSize = in.readFloat();
            int paletteSize = in.readUnsignedByte();
            List<Material> palette = new ArrayList<>(paletteSize);
            AppearanceMaterial[] classes = AppearanceMaterial.values();
            for (int i = 0; i < paletteSize; i++) {
                int material = in.readUnsignedByte();
                if (material >= classes.length) {
                    throw new IllegalArgumentException("unknown material class " + material);
                }
                palette.add(new Material(classes[material], in.readBoolean() ? Optional.of(in.readUTF())
                        : Optional.empty()));
            }
            byte[] cells = new byte[sizeX * sizeY * sizeZ];
            int at = 0;
            while (at < cells.length) {
                byte value = in.readByte();
                int run = readVarInt(in);
                if (run < 1 || at + run > cells.length) {
                    throw new IllegalArgumentException("a run past the grid");
                }
                Arrays.fill(cells, at, at + run, value);
                at += run;
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after an appearance shell");
            }
            return new HullAppearanceShell(target, revision, deep, originX, originY, originZ, sizeX, sizeY, sizeZ,
                    cellSize, palette, cells);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated appearance shell", truncated);
        }
    }

    /**
     * @return the shell's encoded form in parts of at most {@link #CHUNK_BYTES}
     * @throws IllegalArgumentException when it would take more than {@link #MAX_CHUNKS}
     */
    public List<Chunk> chunks() {
        byte[] bytes = encode();
        int count = Math.max(1, (bytes.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
        if (count > MAX_CHUNKS) {
            throw new IllegalArgumentException("a shell of " + bytes.length + " bytes is more than " + MAX_CHUNKS
                    + " chunks");
        }
        List<Chunk> chunks = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int from = index * CHUNK_BYTES;
            chunks.add(new Chunk(target, revision, deep, index, count,
                    Arrays.copyOfRange(bytes, from, Math.min(bytes.length, from + CHUNK_BYTES))));
        }
        return chunks;
    }

    /**
     * @param chunks every part of one shell, in any order
     * @return the shell they make
     * @throws IllegalArgumentException when they are not all of one shell
     */
    public static HullAppearanceShell join(List<Chunk> chunks) {
        Objects.requireNonNull(chunks, "chunks");
        if (chunks.isEmpty()) {
            throw new IllegalArgumentException("no chunks");
        }
        Chunk first = chunks.get(0);
        Chunk[] ordered = new Chunk[first.count()];
        for (Chunk chunk : chunks) {
            if (chunk.target() != first.target() || chunk.revision() != first.revision()
                    || chunk.deep() != first.deep() || chunk.count() != first.count()
                    || ordered[chunk.index()] != null) {
                throw new IllegalArgumentException("chunks of different shells");
            }
            ordered[chunk.index()] = chunk;
        }
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (Chunk chunk : ordered) {
            if (chunk == null) {
                throw new IllegalArgumentException("a chunk is missing");
            }
            joined.writeBytes(chunk.bytes());
        }
        return decode(joined.toByteArray());
    }

    private static void writeVarInt(DataOutputStream out, int value) throws IOException {
        int left = value;
        while ((left & ~0x7F) != 0) {
            out.writeByte((left & 0x7F) | 0x80);
            left >>>= 7;
        }
        out.writeByte(left);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int next = in.readUnsignedByte();
            value |= (next & 0x7F) << shift;
            if ((next & 0x80) == 0) {
                return value;
            }
        }
        throw new IllegalArgumentException("a run length too long");
    }
}
