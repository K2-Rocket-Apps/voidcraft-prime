package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;

/**
 * Codec for {@link LifeSupportExtension}: schema 1 is a single state byte, refused rather than
 * guessed on any other version or value. Guessing here would decide whether a room is being kept
 * breathable across a restart.
 */
public final class LifeSupportExtensionCodec implements ComponentExtensionCodec {

    private static final byte OFF = 0;
    private static final byte ON = 1;

    @Override
    public ComponentTypeId typeId() {
        return AtmosphereTypes.LIFE_SUPPORT;
    }

    @Override
    public int schemaVersion() {
        return LifeSupportExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof LifeSupportExtension unit)) {
            throw new IllegalArgumentException(
                    "not a life support extension: " + extension.getClass().getName());
        }
        return new byte[] {unit.enabled() ? ON : OFF};
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != LifeSupportExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported life support extension schema " + schemaVersion
                            + "; this codec reads version " + LifeSupportExtension.SCHEMA_VERSION);
        }
        if (payload.length != 1) {
            throw new IllegalArgumentException(
                    "life support extension payload must be 1 byte, got " + payload.length);
        }
        byte state = payload[0];
        if (state != ON && state != OFF) {
            throw new IllegalArgumentException("unknown life support state byte " + state);
        }
        return new LifeSupportExtension(state == ON);
    }
}
