package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Versioned byte codec for reactor/thermal state. Derived views are not persisted. Schema
 * version 1 (ADR-0017 D8).
 */
public final class ReactorCodec {

    /** Schema version this build writes. */
    public static final int SCHEMA_VERSION = 1;

    private static final byte[] MAGIC = "VCRT".getBytes(StandardCharsets.US_ASCII);
    private static final int REACTOR_BYTES = Long.BYTES + 1 + Integer.BYTES * 7;

    private ReactorCodec() {
    }

    /**
     * Encodes one ship's reactor stocks, breaker stress, and unprotected counters.
     *
     * @param state the durable state
     * @return independent bytes
     */
    public static byte[] encode(ReactorPersistState state) {
        Objects.requireNonNull(state, "state");
        int bytes = MAGIC.length + Integer.BYTES + Long.BYTES + Integer.BYTES * 3
                + state.reactors().size() * REACTOR_BYTES
                + state.breakerStress().size() * (Long.BYTES + Integer.BYTES)
                + state.unprotectedTicks().size() * (Long.BYTES + Integer.BYTES);
        ByteBuffer buffer = ByteBuffer.allocate(bytes);
        buffer.put(MAGIC);
        buffer.putInt(SCHEMA_VERSION);
        buffer.putLong(state.ship().value());
        buffer.putInt(state.reactors().size());
        for (Map.Entry<PowerNodeId, ReactorState> entry : state.reactors().entrySet()) {
            ReactorState reactor = entry.getValue();
            buffer.putLong(entry.getKey().value());
            buffer.put((byte) reactor.mode().ordinal());
            buffer.putInt(reactor.ceilingWatts());
            buffer.putInt(reactor.targetWatts());
            buffer.putInt(reactor.heat());
            buffer.putInt(reactor.coolant());
            buffer.putInt(reactor.coolingDamagePermille());
            buffer.putInt(reactor.decayHeatPerTick());
            buffer.putInt(reactor.restartTicksRemaining());
        }
        buffer.putInt(state.breakerStress().size());
        for (Map.Entry<PowerNodeId, Integer> entry : state.breakerStress().entrySet()) {
            buffer.putLong(entry.getKey().value());
            buffer.putInt(entry.getValue());
        }
        buffer.putInt(state.unprotectedTicks().size());
        for (Map.Entry<Long, Integer> entry : state.unprotectedTicks().entrySet()) {
            buffer.putLong(entry.getKey());
            buffer.putInt(entry.getValue());
        }
        byte[] encoded = new byte[buffer.position()];
        buffer.flip();
        buffer.get(encoded);
        return encoded;
    }

    /**
     * Decodes bytes previously produced by {@link #encode(ReactorPersistState)}.
     *
     * @param data the body bytes
     * @return the durable state
     */
    public static ReactorPersistState decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length < MAGIC.length + Integer.BYTES + Long.BYTES + Integer.BYTES) {
            throw new IllegalArgumentException("reactor payload is truncated");
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        byte[] magic = new byte[MAGIC.length];
        buffer.get(magic);
        for (int i = 0; i < MAGIC.length; i++) {
            if (magic[i] != MAGIC[i]) {
                throw new IllegalArgumentException("reactor payload magic is not VCRT");
            }
        }
        int version = buffer.getInt();
        if (version != SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported reactor schema " + version);
        }
        ShipKey ship = new ShipKey(buffer.getLong());
        int reactorCount = requireCount(buffer, "reactor");
        Map<PowerNodeId, ReactorState> reactors = new LinkedHashMap<>();
        ReactorMode[] modes = ReactorMode.values();
        for (int i = 0; i < reactorCount; i++) {
            if (buffer.remaining() < REACTOR_BYTES) {
                throw new IllegalArgumentException("reactor payload is truncated");
            }
            PowerNodeId node = new PowerNodeId(buffer.getLong());
            int modeOrdinal = buffer.get() & 0xFF;
            if (modeOrdinal >= modes.length) {
                throw new IllegalArgumentException("unknown reactor mode ordinal " + modeOrdinal);
            }
            reactors.put(node, new ReactorState(
                    modes[modeOrdinal],
                    buffer.getInt(),
                    buffer.getInt(),
                    buffer.getInt(),
                    buffer.getInt(),
                    buffer.getInt(),
                    buffer.getInt(),
                    buffer.getInt()));
        }
        int stressCount = requireCount(buffer, "stress");
        Map<PowerNodeId, Integer> stress = new LinkedHashMap<>();
        for (int i = 0; i < stressCount; i++) {
            if (buffer.remaining() < Long.BYTES + Integer.BYTES) {
                throw new IllegalArgumentException("reactor payload is truncated");
            }
            stress.put(new PowerNodeId(buffer.getLong()), buffer.getInt());
        }
        int unprotectedCount = requireCount(buffer, "unprotected");
        Map<Long, Integer> unprotected = new LinkedHashMap<>();
        for (int i = 0; i < unprotectedCount; i++) {
            if (buffer.remaining() < Long.BYTES + Integer.BYTES) {
                throw new IllegalArgumentException("reactor payload is truncated");
            }
            unprotected.put(buffer.getLong(), buffer.getInt());
        }
        if (buffer.hasRemaining()) {
            throw new IllegalArgumentException("reactor payload has trailing bytes");
        }
        return new ReactorPersistState(ship, reactors, stress, unprotected);
    }

    private static int requireCount(ByteBuffer buffer, String what) {
        if (buffer.remaining() < Integer.BYTES) {
            throw new IllegalArgumentException("reactor payload is truncated");
        }
        int count = buffer.getInt();
        if (count < 0) {
            throw new IllegalArgumentException(what + " count must not be negative");
        }
        return count;
    }
}
