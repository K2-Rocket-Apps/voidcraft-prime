package dev.voidcraft.persistence.component;

import dev.voidcraft.domain.component.ComponentPersistBatch;
import dev.voidcraft.domain.component.ComponentRecordChunk;
import dev.voidcraft.domain.component.ComponentShipPersist;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Objects;

/** Worker-side encoding of one ship's records and its shared mint floor, retained inside the checksummed journal. */
public final class ComponentCheckpointCodec {
    private static final int MAGIC = 0x56435043;
    private static final int VERSION = 1;
    private static final int HEADER = Integer.BYTES * 2 + Long.BYTES;
    /** Larger captures cannot fit even with the smallest record in any supported component schema. */
    public static final int MAX_RECORDS = (PlanetTransfer.MAX_BUNDLE_BYTES - HEADER) / ComponentCodec.MIN_RECORD_BYTES;
    private final ComponentCodec components;

    public ComponentCheckpointCodec(ComponentCodec components) {
        this.components = Objects.requireNonNull(components, "components");
    }

    public record Payload(long nextKeyValue, ComponentShipSnapshot ship) {
        public Payload {
            Objects.requireNonNull(ship, "ship");
            if (ship.ship().reserved() || nextKeyValue <= 0 || ship.records().size() > MAX_RECORDS
                    || ship.records().stream().anyMatch(record -> record.key().value() >= nextKeyValue)) {
                throw new IllegalArgumentException("invalid component checkpoint identity, count or mint floor");
            }
        }

        /** Dirty generations are process-local bookkeeping. Checkpoint writes never acknowledge ordinary dirtiness. */
        public ComponentPersistBatch writeBatch(long minimumNextKey) {
            return new ComponentPersistBatch(0, true, Math.max(nextKeyValue, minimumNextKey),
                    List.of(new ComponentShipPersist(ship.ship(), 0, false,
                            List.of(new ComponentRecordChunk(ship.records())))));
        }
    }

    public Bytes encode(ComponentPersistBatch batch) {
        if (batch.ships().size() != 1 || batch.ships().get(0).deleted()) {
            throw new IllegalArgumentException("component checkpoint requires one live ship");
        }
        var entry = batch.ships().get(0);
        var payload = new Payload(batch.nextKeyValue(), new ComponentShipSnapshot(entry.ship(), entry.records()));
        byte[] body = components.encodeShip(payload.ship());
        if (body.length > PlanetTransfer.MAX_BUNDLE_BYTES - HEADER) {
            throw new IllegalArgumentException("component checkpoint exceeds bundle limit");
        }
        return new Bytes(ByteBuffer.allocate(HEADER + body.length)
                .putInt(MAGIC).putInt(VERSION).putLong(payload.nextKeyValue()).put(body).array());
    }

    public Payload decode(Bytes bytes) {
        if (bytes.size() <= HEADER || bytes.size() > PlanetTransfer.MAX_BUNDLE_BYTES) {
            throw new IllegalArgumentException("invalid component checkpoint size");
        }
        var buffer = ByteBuffer.wrap(bytes.copy());
        if (buffer.getInt() != MAGIC || buffer.getInt() != VERSION) {
            throw new IllegalArgumentException("unsupported component checkpoint format");
        }
        long next = buffer.getLong();
        byte[] body = new byte[buffer.remaining()];
        buffer.get(body);
        return new Payload(next, components.decodeShip(body));
    }
}
