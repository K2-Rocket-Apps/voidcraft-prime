package dev.voidcraft.contract.appearance;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.Optional;

/**
 * The strict, versioned wire form of {@link AppearanceChunkPayload} on {@code voidcraft:appearance_chunk}.
 *
 * <p>Every count is bounded before anything is allocated, so a payload never asks the client for more memory than
 * {@link #MAX_BYTES}' worth of entries.
 */
public final class AppearanceChunkCodec {

    /** The format version written first. */
    public static final int VERSION = 1;

    /** The largest encoded payload: header, a full palette and a full set of cells. */
    public static final int MAX_BYTES = 1 + 4 + 4 + 1 + 4 + AppearanceChunkPayload.MAX_PALETTE * 8 + 4
            + AppearanceChunkPayload.MAX_CELLS * 8;

    /**
     * @param payload the payload
     * @return its bytes
     */
    public byte[] encode(AppearanceChunkPayload payload) {
        Objects.requireNonNull(payload, "payload");
        int palette = payload.originals().length;
        var bytes = new ByteArrayOutputStream(18 + palette * 8 + payload.size() * 8);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeInt(payload.chunkX());
            out.writeInt(payload.chunkZ());
            out.writeBoolean(payload.replace());
            out.writeInt(palette);
            for (int i = 0; i < palette; i++) {
                out.writeInt(payload.original(i));
                out.writeInt(payload.appearance(i));
            }
            out.writeInt(payload.size());
            for (int i = 0; i < payload.size(); i++) {
                out.writeInt(payload.cell(i));
                out.writeInt(payload.paletteRef(i));
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes what the server sent
     * @return the payload, or empty when the bytes are not exactly one well-formed payload
     */
    public Optional<AppearanceChunkPayload> decode(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_BYTES) {
            return Optional.empty();
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != VERSION) {
                return Optional.empty();
            }
            int chunkX = in.readInt();
            int chunkZ = in.readInt();
            boolean replace = in.readBoolean();
            int palette = in.readInt();
            if (palette < 0 || palette > AppearanceChunkPayload.MAX_PALETTE || in.available() < palette * 8) {
                return Optional.empty();
            }
            int[] originals = new int[palette];
            int[] appearances = new int[palette];
            for (int i = 0; i < palette; i++) {
                originals[i] = in.readInt();
                appearances[i] = in.readInt();
            }
            int count = in.readInt();
            if (count < 0 || count > AppearanceChunkPayload.MAX_CELLS || in.available() != count * 8) {
                return Optional.empty();
            }
            int[] cells = new int[count];
            int[] refs = new int[count];
            for (int i = 0; i < count; i++) {
                cells[i] = in.readInt();
                refs[i] = in.readInt();
            }
            return Optional.of(new AppearanceChunkPayload(chunkX, chunkZ, replace, originals, appearances, cells,
                    refs));
        } catch (IOException | IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
