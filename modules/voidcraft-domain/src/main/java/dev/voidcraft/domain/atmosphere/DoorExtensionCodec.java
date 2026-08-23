package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;

/**
 * Codec for {@link DoorExtension}: schema 1 is a single state byte. Any other schema version or
 * byte value is refused rather than guessed, because guessing here would decide whether a room is
 * sealed.
 */
public final class DoorExtensionCodec implements ComponentExtensionCodec {

    private static final byte CLOSED = 0;
    private static final byte OPEN = 1;

    @Override
    public ComponentTypeId typeId() {
        return AtmosphereTypes.DOOR;
    }

    @Override
    public int schemaVersion() {
        return DoorExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof DoorExtension door)) {
            throw new IllegalArgumentException(
                    "not a door extension: " + extension.getClass().getName());
        }
        return new byte[] {door.open() ? OPEN : CLOSED};
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != DoorExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported door extension schema " + schemaVersion
                            + "; this codec reads version " + DoorExtension.SCHEMA_VERSION);
        }
        if (payload.length != 1) {
            throw new IllegalArgumentException(
                    "door extension payload must be 1 byte, got " + payload.length);
        }
        byte state = payload[0];
        if (state != OPEN && state != CLOSED) {
            throw new IllegalArgumentException("unknown door state byte " + state);
        }
        return new DoorExtension(state == OPEN);
    }
}
