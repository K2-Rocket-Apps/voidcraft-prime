package dev.voidcraft.contract.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0187 C9: the Helm chase page's wire form, {@code voidcraft:warp_chase}, versioned and bounded. A reckoning's why
 * is its {@link Warp.Refusal} ordinal, so its words are the client's own {@code text()} and {@code fix()}.
 */
public final class WarpChaseCodec {

    /** The wire version: 2 since a row carries her top factor. */
    public static final int VERSION = 2;

    private static final int NONE = 255;
    private static final int NAME_BYTES = 2 + 3 * WarpFieldReading.NAME_LIMIT;

    /** The most one row takes: three names at their longest, three bytes a char. */
    public static final int MAX_ROW_BYTES = 4 + NAME_BYTES + 1 + 1 + 1 + 2 * NAME_BYTES + 2 + 4 + 4 + 1
            + (1 + 4 + 2 + 1 + 1);

    /** The most one page takes. */
    public static final int MAX_BYTES = 1 + 1 + 1 + 1 + 1 + 4 + 1 + WarpChaseProjection.MAX_ROWS * MAX_ROW_BYTES;

    /**
     * @param page a page
     * @return its bytes
     */
    public byte[] encode(WarpChaseProjection page) {
        Objects.requireNonNull(page, "page");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(page.side().ordinal());
            out.writeByte(page.join().ordinal());
            out.writeByte(page.mates());
            out.writeByte(page.cap());
            out.writeInt(page.chased());
            out.writeByte(page.rows().size());
            for (WarpChaseProjection.Row row : page.rows()) {
                out.writeInt(row.handle());
                out.writeUTF(row.label());
                out.writeByte(row.kind().map(Enum::ordinal).orElse(NONE));
                out.writeByte(row.factor());
                out.writeByte(row.topFactor());
                out.writeUTF(row.fromName());
                out.writeUTF(row.toName());
                out.writeShort(row.progressPermille());
                out.writeInt(row.etaTicks());
                out.writeInt(row.wakeAgeTicks());
                out.writeBoolean(row.chance().isPresent());
                if (row.chance().isPresent()) {
                    WarpChaseProjection.Catch chance = row.chance().get();
                    out.writeByte(chance.why().ordinal());
                    out.writeInt(chance.ticks());
                    out.writeShort(chance.permille());
                    out.writeByte(chance.yours());
                    out.writeByte(chance.hers());
                }
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > MAX_BYTES) {
            throw new IllegalArgumentException("warp chase page exceeds its budget");
        }
        return encoded;
    }

    /**
     * @param bytes a page's bytes
     * @return the page
     * @throws IllegalArgumentException when the bytes are not exactly one valid page
     */
    public WarpChaseProjection decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("warp chase page is empty or exceeds its budget");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported warp chase version");
            }
            WarpChaseProjection.Side side = constant(WarpChaseProjection.Side.values(), in.readUnsignedByte());
            Warp.ChaseJoin join = constant(Warp.ChaseJoin.values(), in.readUnsignedByte());
            int mates = in.readUnsignedByte();
            int cap = in.readUnsignedByte();
            int chased = in.readInt();
            int count = in.readUnsignedByte();
            if (count > WarpChaseProjection.MAX_ROWS) {
                throw new IllegalArgumentException("too many warp chase rows");
            }
            List<WarpChaseProjection.Row> rows = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int handle = in.readInt();
                String label = in.readUTF();
                int kindCode = in.readUnsignedByte();
                Optional<Warp.Kind> kind = kindCode == NONE ? Optional.empty()
                        : Optional.of(constant(Warp.Kind.values(), kindCode));
                int factor = in.readUnsignedByte();
                int top = in.readUnsignedByte();
                String from = in.readUTF();
                String to = in.readUTF();
                int progress = in.readUnsignedShort();
                int eta = in.readInt();
                int age = in.readInt();
                int present = in.readUnsignedByte();
                if (present > 1) {
                    throw new IllegalArgumentException("invalid warp chase reckoning presence");
                }
                Optional<WarpChaseProjection.Catch> chance = Optional.empty();
                if (present == 1) {
                    Warp.Refusal why = constant(Warp.Refusal.values(), in.readUnsignedByte());
                    int ticks = in.readInt();
                    int permille = in.readUnsignedShort();
                    int yours = in.readUnsignedByte();
                    int hers = in.readUnsignedByte();
                    chance = Optional.of(new WarpChaseProjection.Catch(why, ticks, permille, yours, hers));
                }
                rows.add(new WarpChaseProjection.Row(handle, label, kind, factor, top, from, to, progress, eta, age,
                        chance));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing warp chase bytes");
            }
            return new WarpChaseProjection(rows, chased, side, join, mates, cap);
        } catch (IOException truncated) {
            throw new IllegalArgumentException("truncated warp chase page", truncated);
        }
    }

    private static <T> T constant(T[] values, int code) {
        if (code < 0 || code >= values.length) {
            throw new IllegalArgumentException("unknown warp chase code " + code);
        }
        return values[code];
    }
}
