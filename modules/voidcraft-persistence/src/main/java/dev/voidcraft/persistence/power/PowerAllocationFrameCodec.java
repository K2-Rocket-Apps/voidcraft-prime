package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerAllocationCodec;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Versioned Voidcraft bytes for one ship's allocation state.
 *
 * <p>Outer frame matches the power graph store: 8-byte CRC-32, 4-byte schema version, then the
 * {@code VCPA} body. A newer frame or inner schema is refused. Stored energy and priorities are
 * the durable truth; derived flows rebuild in P5.
 */
public final class PowerAllocationFrameCodec {

    static final int CURRENT_VERSION = 1;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    /**
     * Encodes one ship's allocation state at {@link #CURRENT_VERSION}.
     *
     * @param state the durable state
     * @return framed checksummed bytes
     */
    public byte[] encode(PowerAllocationPersistState state) {
        Objects.requireNonNull(state, "state");
        return PowerCodec.frame(CURRENT_VERSION, PowerAllocationCodec.encode(state));
    }

    /**
     * Decodes bytes previously produced by {@link #encode(PowerAllocationPersistState)}.
     *
     * @param data the framed bytes
     * @return the durable state
     */
    public PowerAllocationPersistState decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        DecodedBody decoded = decodeFramed(data);
        if (decoded.version() != CURRENT_VERSION) {
            throw new UnsupportedPowerSchemaException(
                    "unsupported allocation schema " + decoded.version());
        }
        refuseNewerBody(decoded.body());
        try {
            return PowerAllocationCodec.decode(decoded.body());
        } catch (IllegalArgumentException malformed) {
            throw new CorruptPowerDataException("allocation data is malformed", malformed);
        }
    }

    private static void refuseNewerBody(byte[] body) {
        byte[] magic = {'V', 'C', 'P', 'A'};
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
        if (innerVersion != PowerAllocationCodec.SCHEMA_VERSION) {
            throw new UnsupportedPowerSchemaException(
                    "unsupported allocation inner schema " + innerVersion);
        }
    }

    private DecodedBody decodeFramed(byte[] data) {
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptPowerDataException(
                    "allocation data too short to hold a header: " + data.length + " bytes");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            long expected = in.readLong();
            byte[] payload = in.readAllBytes();
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (checksum.getValue() != expected) {
                throw new CorruptPowerDataException("allocation checksum mismatch");
            }
            DataInputStream payloadIn = new DataInputStream(new ByteArrayInputStream(payload));
            int version = payloadIn.readInt();
            byte[] body = payloadIn.readAllBytes();
            return new DecodedBody(version, body);
        } catch (EOFException truncated) {
            throw new CorruptPowerDataException("allocation data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptPowerDataException("failed to read allocation data", failed);
        }
    }

    private record DecodedBody(int version, byte[] body) {
    }
}
