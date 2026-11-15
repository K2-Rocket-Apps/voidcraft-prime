package dev.voidcraft.contract.appearance;

import dev.voidcraft.model.appearance.AppearanceFilter;
import dev.voidcraft.model.appearance.AppearanceOperation;
import dev.voidcraft.model.appearance.AppearanceSelection;
import dev.voidcraft.model.space.BlockCell;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

/**
 * The strict, versioned wire form of {@link AppearanceRequest} on {@code voidcraft:appearance_request}.
 *
 * <p>Decoding never throws on hostile bytes: anything malformed, out of range, oversized or trailing is refused as
 * a whole and the request is dropped before the server reads a single block.
 */
public final class AppearanceRequestCodec {

    /** The format version written first. */
    public static final int VERSION = 1;

    /** The largest encoded request: header, a maximal id, the selection, filter and limit. */
    public static final int MAX_BYTES = 1 + 1 + 2 + AppearanceRequest.MAX_ID_LENGTH + 12 + 6 + 1 + 1 + 4;

    /**
     * @param request the request
     * @return its bytes
     */
    public byte[] encode(AppearanceRequest request) {
        Objects.requireNonNull(request, "request");
        var bytes = new ByteArrayOutputStream(64);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(request.operation().ordinal());
            byte[] id = request.appearance().getBytes(StandardCharsets.US_ASCII);
            out.writeShort(id.length);
            out.write(id);
            AppearanceSelection selection = request.selection();
            out.writeInt(selection.anchor().x());
            out.writeInt(selection.anchor().y());
            out.writeInt(selection.anchor().z());
            for (AppearanceSelection.Side side : AppearanceSelection.Side.values()) {
                out.writeByte(selection.extents().toward(side));
            }
            out.writeByte(selection.shape().ordinal());
            out.writeByte(request.filter().ordinal());
            out.writeInt(request.limit());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes what a client sent
     * @return the request, or empty when the bytes are not exactly one well-formed request
     */
    public Optional<AppearanceRequest> decode(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_BYTES) {
            return Optional.empty();
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != VERSION) {
                return Optional.empty();
            }
            int operationIndex = in.readUnsignedByte();
            if (operationIndex >= AppearanceOperation.values().length) {
                return Optional.empty();
            }
            int idLength = in.readUnsignedShort();
            if (idLength > AppearanceRequest.MAX_ID_LENGTH) {
                return Optional.empty();
            }
            byte[] id = in.readNBytes(idLength);
            if (id.length != idLength) {
                return Optional.empty();
            }
            for (byte b : id) {
                if (b < 0x20 || b > 0x7E) {
                    return Optional.empty();
                }
            }
            BlockCell anchor = new BlockCell(in.readInt(), in.readInt(), in.readInt());
            int[] reach = new int[AppearanceSelection.Side.values().length];
            for (int i = 0; i < reach.length; i++) {
                reach[i] = in.readUnsignedByte();
                if (reach[i] > AppearanceSelection.MAX_EXTENT) {
                    return Optional.empty();
                }
            }
            int shapeIndex = in.readUnsignedByte();
            int filterIndex = in.readUnsignedByte();
            if (shapeIndex >= AppearanceSelection.Shape.values().length
                    || filterIndex >= AppearanceFilter.values().length) {
                return Optional.empty();
            }
            int limit = in.readInt();
            if (in.available() != 0) {
                return Optional.empty();
            }
            var extents = new AppearanceSelection.Extents(reach[0], reach[1], reach[2], reach[3], reach[4], reach[5]);
            var selection = new AppearanceSelection(anchor, extents, AppearanceSelection.Shape.values()[shapeIndex]);
            return Optional.of(new AppearanceRequest(AppearanceOperation.values()[operationIndex],
                    new String(id, StandardCharsets.US_ASCII), selection, AppearanceFilter.values()[filterIndex],
                    limit));
        } catch (IOException | IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
