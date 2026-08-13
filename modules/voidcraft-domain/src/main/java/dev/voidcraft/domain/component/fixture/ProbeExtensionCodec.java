package dev.voidcraft.domain.component.fixture;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Codec for {@link ProbeExtension}: schema 1 is a single 32-bit integer. Any other schema version
 * is refused rather than guessed.
 */
public final class ProbeExtensionCodec implements ComponentExtensionCodec {

    @Override
    public ComponentTypeId typeId() {
        return ProbeExtension.TYPE;
    }

    @Override
    public int schemaVersion() {
        return ProbeExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof ProbeExtension probe)) {
            throw new IllegalArgumentException("not a probe extension: " + extension.getClass().getName());
        }
        ByteBuffer buffer = ByteBuffer.allocate(Integer.BYTES);
        buffer.putInt(probe.reading());
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != ProbeExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported probe extension schema " + schemaVersion
                            + "; this codec reads version " + ProbeExtension.SCHEMA_VERSION);
        }
        if (payload.length != Integer.BYTES) {
            throw new IllegalArgumentException(
                    "probe extension payload must be " + Integer.BYTES + " bytes, got " + payload.length);
        }
        return new ProbeExtension(ByteBuffer.wrap(payload).getInt());
    }
}
