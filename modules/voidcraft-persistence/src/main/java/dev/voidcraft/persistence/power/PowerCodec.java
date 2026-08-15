package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerGraph;
import dev.voidcraft.domain.power.PowerGraphCodec;
import dev.voidcraft.domain.power.PowerGraphPersistState;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Versioned Voidcraft bytes for one ship's power graph.
 *
 * <p>Outer frame matches identity, components, and shields: 8-byte CRC-32, 4-byte schema
 * version, then the body. The body is ADR-0012's {@link PowerGraphCodec} encoding — ship key,
 * topology version, mint counters, nodes, and edges — which carries its own magic and version so
 * the prototype fixtures from Issue #14 stay readable by the same decoder. A newer frame version
 * is refused. No production predecessor exists, so there is no migration chain yet.
 */
public final class PowerCodec {

    /** The schema version this build writes, and the newest one it will read. */
    static final int CURRENT_VERSION = 1;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    /**
     * Encodes one ship's durable graph at {@link #CURRENT_VERSION}.
     *
     * @param state the durable graph
     * @return framed checksummed bytes
     */
    public byte[] encode(PowerGraphPersistState state) {
        Objects.requireNonNull(state, "state");
        PowerGraph graph = PowerGraph.fromSnapshot(state.ship(), state.snapshot());
        graph.restoreMintCounters(state.nodeMint(), state.edgeMint());
        return frame(CURRENT_VERSION, PowerGraphCodec.encode(graph));
    }

    /**
     * Decodes bytes previously produced by {@link #encode(PowerGraphPersistState)}.
     *
     * @param data the framed bytes
     * @return the durable graph
     */
    public PowerGraphPersistState decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        DecodedBody decoded = decodeFramed(data);
        if (decoded.version() != CURRENT_VERSION) {
            throw new UnsupportedPowerSchemaException(
                    "unsupported power schema " + decoded.version());
        }
        refuseNewerBody(decoded.body());
        try {
            return PowerGraphPersistState.of(PowerGraphCodec.decode(decoded.body()));
        } catch (IllegalArgumentException malformed) {
            throw new CorruptPowerDataException("power data is malformed", malformed);
        }
    }

    /**
     * A checksum-valid body whose inner graph schema is newer than this build reads is a version
     * refusal, not corruption — the operator's recovery is an upgrade, not a restore. The inner
     * magic is {@code VCPW}, per {@link PowerGraphCodec}.
     */
    private static void refuseNewerBody(byte[] body) {
        byte[] magic = {'V', 'C', 'P', 'W'};
        if (body.length < magic.length + Integer.BYTES) {
            return;
        }
        for (int i = 0; i < magic.length; i++) {
            if (body[i] != magic[i]) {
                return;
            }
        }
        int innerVersion = ((body[4] & 0xFF) << 24) | ((body[5] & 0xFF) << 16)
                | ((body[6] & 0xFF) << 8) | (body[7] & 0xFF);
        if (innerVersion != PowerGraphCodec.SCHEMA_VERSION) {
            throw new UnsupportedPowerSchemaException(
                    "unsupported power graph schema " + innerVersion);
        }
    }

    static byte[] frame(int version, byte[] body) {
        ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream();
        try (DataOutputStream payloadOut = new DataOutputStream(payloadBytes)) {
            payloadOut.writeInt(version);
            payloadOut.write(body);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] payload = payloadBytes.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream framedOut = new DataOutputStream(framed)) {
            framedOut.writeLong(checksum.getValue());
            framedOut.write(payload);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return framed.toByteArray();
    }

    private DecodedBody decodeFramed(byte[] data) {
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptPowerDataException(
                    "power data too short to hold a header: " + data.length + " bytes");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            long expected = in.readLong();
            byte[] payload = in.readAllBytes();
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (checksum.getValue() != expected) {
                throw new CorruptPowerDataException("power checksum mismatch");
            }
            DataInputStream payloadIn = new DataInputStream(new ByteArrayInputStream(payload));
            int version = payloadIn.readInt();
            byte[] body = payloadIn.readAllBytes();
            return new DecodedBody(version, body);
        } catch (EOFException truncated) {
            throw new CorruptPowerDataException("power data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptPowerDataException("failed to read power data", failed);
        }
    }

    private record DecodedBody(int version, byte[] body) {
    }
}
