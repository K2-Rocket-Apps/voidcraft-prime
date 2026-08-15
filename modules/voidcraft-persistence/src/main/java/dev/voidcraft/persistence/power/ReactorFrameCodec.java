package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorCodec;
import dev.voidcraft.domain.power.ReactorPersistState;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Versioned Voidcraft bytes for one ship's reactor/thermal state.
 *
 * <p>Outer frame matches the power stores: 8-byte CRC-32, 4-byte schema version, then the
 * {@code VCRT} body (ADR-0017 D8). A newer frame or inner schema is refused. Reactor stocks,
 * breaker stress, and unprotected counters are the durable truth; views and queues rebuild.
 */
public final class ReactorFrameCodec {

    static final int CURRENT_VERSION = 1;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    /**
     * Encodes one ship's reactor state at {@link #CURRENT_VERSION}.
     *
     * @param state the durable state
     * @return framed checksummed bytes
     */
    public byte[] encode(ReactorPersistState state) {
        Objects.requireNonNull(state, "state");
        return PowerCodec.frame(CURRENT_VERSION, ReactorCodec.encode(state));
    }

    /**
     * Decodes bytes previously produced by {@link #encode(ReactorPersistState)}.
     *
     * @param data the framed bytes
     * @return the durable state
     */
    public ReactorPersistState decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        DecodedBody decoded = decodeFramed(data);
        if (decoded.version() != CURRENT_VERSION) {
            throw new UnsupportedPowerSchemaException(
                    "unsupported reactor schema " + decoded.version());
        }
        refuseNewerBody(decoded.body());
        try {
            return ReactorCodec.decode(decoded.body());
        } catch (IllegalArgumentException malformed) {
            throw new CorruptPowerDataException("reactor data is malformed", malformed);
        }
    }

    private static void refuseNewerBody(byte[] body) {
        byte[] magic = {'V', 'C', 'R', 'T'};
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
        if (innerVersion != ReactorCodec.SCHEMA_VERSION) {
            throw new UnsupportedPowerSchemaException(
                    "unsupported reactor inner schema " + innerVersion);
        }
    }

    private DecodedBody decodeFramed(byte[] data) {
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptPowerDataException(
                    "reactor data too short to hold a header: " + data.length + " bytes");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            long expected = in.readLong();
            byte[] payload = in.readAllBytes();
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (checksum.getValue() != expected) {
                throw new CorruptPowerDataException("reactor checksum mismatch");
            }
            DataInputStream payloadIn = new DataInputStream(new ByteArrayInputStream(payload));
            int version = payloadIn.readInt();
            byte[] body = payloadIn.readAllBytes();
            return new DecodedBody(version, body);
        } catch (EOFException truncated) {
            throw new CorruptPowerDataException("reactor data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptPowerDataException("failed to read reactor data", failed);
        }
    }

    private record DecodedBody(int version, byte[] body) {
    }
}
