package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Versioned byte codec for allocation state. Derived flows are not persisted. Schema version 1.
 */
public final class PowerAllocationCodec {

    /** Schema version this build writes. */
    public static final int SCHEMA_VERSION = 1;

    private static final byte[] MAGIC = "VCPA".getBytes(StandardCharsets.US_ASCII);

    private PowerAllocationCodec() {
    }

    /**
     * Encodes one ship's stored energy and priorities.
     *
     * @param state the durable state
     * @return independent bytes
     */
    public static byte[] encode(PowerAllocationPersistState state) {
        Objects.requireNonNull(state, "state");
        int bytes = 32 + state.storedEnergy().size() * 12 + state.priorities().size() * 9;
        ByteBuffer buffer = ByteBuffer.allocate(bytes);
        buffer.put(MAGIC);
        buffer.putInt(SCHEMA_VERSION);
        buffer.putLong(state.ship().value());
        buffer.putInt(state.storedEnergy().size());
        for (Map.Entry<PowerNodeId, Integer> entry : state.storedEnergy().entrySet()) {
            buffer.putLong(entry.getKey().value());
            buffer.putInt(entry.getValue());
        }
        buffer.putInt(state.priorities().size());
        for (Map.Entry<PowerNodeId, PowerPriority> entry : state.priorities().entrySet()) {
            buffer.putLong(entry.getKey().value());
            buffer.put((byte) entry.getValue().ordinal());
        }
        byte[] encoded = new byte[buffer.position()];
        buffer.flip();
        buffer.get(encoded);
        return encoded;
    }

    /**
     * Decodes bytes previously produced by {@link #encode(PowerAllocationPersistState)}.
     *
     * @param data the body bytes
     * @return the durable state
     */
    public static PowerAllocationPersistState decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length < MAGIC.length + Integer.BYTES + Long.BYTES + Integer.BYTES * 2) {
            throw new IllegalArgumentException("allocation payload is truncated");
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        byte[] magic = new byte[MAGIC.length];
        buffer.get(magic);
        for (int i = 0; i < MAGIC.length; i++) {
            if (magic[i] != MAGIC[i]) {
                throw new IllegalArgumentException("allocation payload magic is not VCPA");
            }
        }
        int version = buffer.getInt();
        if (version != SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported allocation schema " + version);
        }
        ShipKey ship = new ShipKey(buffer.getLong());
        int storedCount = buffer.getInt();
        if (storedCount < 0) {
            throw new IllegalArgumentException("stored count must not be negative");
        }
        Map<PowerNodeId, Integer> stored = new LinkedHashMap<>();
        for (int i = 0; i < storedCount; i++) {
            if (buffer.remaining() < Long.BYTES + Integer.BYTES) {
                throw new IllegalArgumentException("allocation payload is truncated");
            }
            stored.put(new PowerNodeId(buffer.getLong()), buffer.getInt());
        }
        if (buffer.remaining() < Integer.BYTES) {
            throw new IllegalArgumentException("allocation payload is truncated");
        }
        int priorityCount = buffer.getInt();
        if (priorityCount < 0) {
            throw new IllegalArgumentException("priority count must not be negative");
        }
        Map<PowerNodeId, PowerPriority> priorities = new LinkedHashMap<>();
        PowerPriority[] bands = PowerPriority.values();
        for (int i = 0; i < priorityCount; i++) {
            if (buffer.remaining() < Long.BYTES + 1) {
                throw new IllegalArgumentException("allocation payload is truncated");
            }
            PowerNodeId node = new PowerNodeId(buffer.getLong());
            int ordinal = buffer.get() & 0xFF;
            if (ordinal >= bands.length) {
                throw new IllegalArgumentException("unknown power priority ordinal " + ordinal);
            }
            priorities.put(node, bands[ordinal]);
        }
        if (buffer.hasRemaining()) {
            throw new IllegalArgumentException("allocation payload has trailing bytes");
        }
        return new PowerAllocationPersistState(ship, stored, priorities);
    }
}
