package dev.voidcraft.domain.power;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Codec for {@link PowerLinkExtension}: schema 1 is two fixed-width big-endian ints and one
 * switch byte. Any other schema version is refused rather than guessed.
 *
 * <p>One codec class serves all five power node types because the payload is identical; each
 * type's descriptor gets its own instance so {@link #typeId()} answers the type it was registered
 * for, and a payload decoded under the wrong type is refused by {@link PowerLinkExtension}'s own
 * type check.
 */
public final class PowerLinkExtensionCodec implements ComponentExtensionCodec {

    private static final byte OPEN = 0;
    private static final byte CLOSED = 1;
    private static final int LENGTH = Integer.BYTES * 2 + 1;

    private final ComponentTypeId typeId;

    /**
     * @param typeId the power node type this instance is registered for
     */
    public PowerLinkExtensionCodec(ComponentTypeId typeId) {
        this.typeId = Objects.requireNonNull(typeId, "typeId");
        if (!PowerTypes.isPowerType(typeId)) {
            throw new IllegalArgumentException(typeId + " is not a power node type");
        }
    }

    @Override
    public ComponentTypeId typeId() {
        return typeId;
    }

    @Override
    public int schemaVersion() {
        return PowerLinkExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof PowerLinkExtension link)) {
            throw new IllegalArgumentException(
                    "not a power link extension: " + extension.getClass().getName());
        }
        ByteBuffer buffer = ByteBuffer.allocate(LENGTH);
        buffer.putInt(link.declaredCapacity());
        buffer.putInt(link.linkCapacity());
        buffer.put(link.closed() ? CLOSED : OPEN);
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != PowerLinkExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported power link extension schema " + schemaVersion
                            + "; this codec reads version " + PowerLinkExtension.SCHEMA_VERSION);
        }
        if (payload.length != LENGTH) {
            throw new IllegalArgumentException(
                    "power link extension payload must be " + LENGTH + " bytes, got "
                            + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        int declaredCapacity = buffer.getInt();
        int linkCapacity = buffer.getInt();
        byte switchByte = buffer.get();
        if (switchByte != OPEN && switchByte != CLOSED) {
            throw new IllegalArgumentException("unknown breaker switch byte " + switchByte);
        }
        return new PowerLinkExtension(typeId, declaredCapacity, linkCapacity, switchByte == CLOSED);
    }
}
