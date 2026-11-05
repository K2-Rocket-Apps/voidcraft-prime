package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32;

/**
 * The transport journal's record format (ADR-0153 D3).
 *
 * <p>A segment is a run of records, each {@code [int length][int ~length][body][int crc32(body)]}, where the body
 * starts with {@link #VERSION} and a type byte. The complemented length guards the length itself, so a corrupted length
 * is never mistaken for a short write. {@link #decode} returns every whole record; a tail shorter than its valid
 * declared length, or a tail of zero bytes (a file extended before its data reached the disk), is a write a crash cut
 * short and is ignored, while anything else that is wrong (a bad length check, checksum, version or contents) makes
 * the segment unreadable ({@link CorruptJournalException}), for the store to set it aside as {@code .unreadable}.
 * The full byte layout is recorded in ADR-0153 amendment 1.
 */
public final class TransportJournalCodec {

    /** The record format version written in every body. */
    public static final byte VERSION = 1;
    /** The largest body accepted, in bytes: an intent of the most passengers with long dimension names fits. */
    public static final int MAX_BODY = 64 * 1024;

    private static final byte INTENT = 1;
    private static final byte COMMITTED = 2;
    private static final byte SETTLED = 3;
    private static final byte SHIP_ANCHOR = 0;
    private static final byte WORLD_ANCHOR = 1;

    private TransportJournalCodec() {
    }

    /**
     * @param entry a record
     * @return its framed bytes, ready to append to a segment
     */
    public static byte[] encode(TransportJournalEntry entry) {
        ByteArrayOutputStream bodyBytes = new ByteArrayOutputStream();
        try (DataOutputStream body = new DataOutputStream(bodyBytes)) {
            body.writeByte(VERSION);
            if (entry instanceof TransportJournalEntry.Intent intent) {
                body.writeByte(INTENT);
                writeHeader(body, intent);
                body.writeByte(intent.kind().ordinal());
                body.writeLong(intent.installation().value());
                body.writeInt(intent.moves().size());
                for (TransportJournalEntry.PlannedMove move : intent.moves()) {
                    writeUuid(body, move.actor());
                    writeAnchor(body, move.from());
                    writeAnchor(body, move.to());
                }
            } else if (entry instanceof TransportJournalEntry.Committed committed) {
                body.writeByte(COMMITTED);
                writeHeader(body, committed);
                writeUuid(body, committed.actor());
            } else {
                TransportJournalEntry.Settled settled = (TransportJournalEntry.Settled) entry;
                body.writeByte(SETTLED);
                writeHeader(body, settled);
                body.writeByte(settled.outcome().ordinal());
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] payload = bodyBytes.toByteArray();
        if (payload.length > MAX_BODY) {
            throw new IllegalArgumentException("a journal record body may be at most " + MAX_BODY + " bytes, got "
                    + payload.length);
        }
        CRC32 crc = new CRC32();
        crc.update(payload);
        return ByteBuffer.allocate(8 + payload.length + 4).putInt(payload.length).putInt(~payload.length).put(payload)
                .putInt((int) crc.getValue()).array();
    }

    /**
     * @param segment a segment's bytes
     * @return every whole record, in order; a torn tail is dropped
     * @throws CorruptJournalException when a whole record is not valid
     */
    public static List<TransportJournalEntry> decode(byte[] segment) {
        List<TransportJournalEntry> entries = new ArrayList<>();
        ByteBuffer in = ByteBuffer.wrap(segment);
        while (in.hasRemaining()) {
            int start = in.position();
            if (allZero(in) || in.remaining() < 8) {
                break;
            }
            int length = in.getInt();
            int check = in.getInt();
            if (check != ~length || length < 2 || length > MAX_BODY) {
                throw new CorruptJournalException("bad record header at offset " + start);
            }
            if (in.remaining() < length + 4) {
                break;
            }
            byte[] payload = new byte[length];
            in.get(payload);
            int stored = in.getInt();
            CRC32 crc = new CRC32();
            crc.update(payload);
            if ((int) crc.getValue() != stored) {
                throw new CorruptJournalException("checksum mismatch at offset " + start);
            }
            entries.add(readBody(payload));
        }
        return List.copyOf(entries);
    }

    private static boolean allZero(ByteBuffer in) {
        for (int i = in.position(); i < in.limit(); i++) {
            if (in.get(i) != 0) {
                return false;
            }
        }
        return true;
    }

    private static TransportJournalEntry readBody(byte[] payload) {
        try (DataInputStream body = new DataInputStream(new ByteArrayInputStream(payload))) {
            byte version = body.readByte();
            if (version != VERSION) {
                throw new CorruptJournalException("unknown record version " + version);
            }
            byte type = body.readByte();
            TransportOperationId operation = new TransportOperationId(readUuid(body), body.readLong());
            long tick = body.readLong();
            TransportJournalEntry entry = switch (type) {
                case INTENT -> {
                    TransportOperationKind kind = enumAt(TransportOperationKind.values(), body.readByte());
                    ComponentKey installation = new ComponentKey(body.readLong());
                    int count = body.readInt();
                    if (count < 1 || count > TransportJournalEntry.Intent.MAX_PASSENGERS) {
                        throw new CorruptJournalException("intent with " + count + " passengers");
                    }
                    List<TransportJournalEntry.PlannedMove> moves = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        moves.add(new TransportJournalEntry.PlannedMove(readUuid(body), readAnchor(body),
                                readAnchor(body)));
                    }
                    yield new TransportJournalEntry.Intent(operation, kind, installation, moves, tick);
                }
                case COMMITTED -> new TransportJournalEntry.Committed(operation, readUuid(body), tick);
                case SETTLED -> new TransportJournalEntry.Settled(operation,
                        enumAt(TransportJournalEntry.Outcome.values(), body.readByte()), tick);
                default -> throw new CorruptJournalException("unknown record type " + type);
            };
            if (body.available() != 0) {
                throw new CorruptJournalException("trailing bytes in a record body");
            }
            return entry;
        } catch (IOException | IllegalArgumentException malformed) {
            throw new CorruptJournalException("malformed record: " + malformed.getMessage());
        }
    }

    private static <E extends Enum<E>> E enumAt(E[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new CorruptJournalException("unknown ordinal " + ordinal);
        }
        return values[ordinal];
    }

    private static void writeHeader(DataOutputStream body, TransportJournalEntry entry) throws IOException {
        writeUuid(body, entry.operation().id());
        body.writeLong(entry.operation().serverEpoch());
        body.writeLong(entry.tick());
    }

    private static void writeUuid(DataOutputStream body, UUID id) throws IOException {
        body.writeLong(id.getMostSignificantBits());
        body.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream body) throws IOException {
        return new UUID(body.readLong(), body.readLong());
    }

    private static void writeAnchor(DataOutputStream body, TransportAnchor anchor) throws IOException {
        if (anchor instanceof TransportAnchor.Ship ship) {
            body.writeByte(SHIP_ANCHOR);
            body.writeLong(ship.ship().value());
            body.writeDouble(ship.feet().x());
            body.writeDouble(ship.feet().y());
            body.writeDouble(ship.feet().z());
        } else {
            TransportAnchor.World world = (TransportAnchor.World) anchor;
            body.writeByte(WORLD_ANCHOR);
            body.writeUTF(world.dimension().namespace());
            body.writeUTF(world.dimension().path());
            body.writeDouble(world.feet().x());
            body.writeDouble(world.feet().y());
            body.writeDouble(world.feet().z());
        }
    }

    private static TransportAnchor readAnchor(DataInputStream body) throws IOException {
        byte tag = body.readByte();
        return switch (tag) {
            case SHIP_ANCHOR -> new TransportAnchor.Ship(new ShipKey(body.readLong()),
                    new ModelPoint(body.readDouble(), body.readDouble(), body.readDouble()));
            case WORLD_ANCHOR -> new TransportAnchor.World(new DimensionKey(body.readUTF(), body.readUTF()),
                    new WorldPoint(body.readDouble(), body.readDouble(), body.readDouble()));
            default -> throw new CorruptJournalException("unknown anchor tag " + tag);
        };
    }

    /** A whole record in a segment is not valid; the segment must be set aside. */
    public static final class CorruptJournalException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /**
         * @param message what is wrong
         */
        public CorruptJournalException(String message) {
            super(message);
        }
    }
}
