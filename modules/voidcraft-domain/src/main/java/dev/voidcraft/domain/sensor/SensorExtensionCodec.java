package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import java.util.Objects;

/**
 * The wire and disk format for one sensor array's commanded mode.
 *
 * <p>One byte: the mode ordinal. Decoding is strict in the same way every other codec in this
 * repository is — an unknown schema version, a wrong length, or an out-of-range ordinal is a
 * refusal rather than a default, because an array silently restored to
 * {@link SensorMode#PASSIVE} would be a ship that quietly stopped scanning deep after a restart
 * and never said so.
 */
public final class SensorExtensionCodec implements ComponentExtensionCodec {

    private static final int ENCODED_LENGTH = 1;

    private final ComponentTypeId typeId;

    /**
     * @param typeId the array type this codec serves
     */
    public SensorExtensionCodec(ComponentTypeId typeId) {
        this.typeId = Objects.requireNonNull(typeId, "typeId");
    }

    @Override
    public ComponentTypeId typeId() {
        return typeId;
    }

    @Override
    public int schemaVersion() {
        return SensorExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof SensorExtension sensor)) {
            throw new IllegalArgumentException(
                    "expected a sensor extension, got " + extension.getClass().getName());
        }
        if (!sensor.typeId().equals(typeId)) {
            throw new IllegalArgumentException(
                    "extension type " + sensor.typeId() + " does not match codec type " + typeId);
        }
        return new byte[] {(byte) sensor.mode().ordinal()};
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != SensorExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported sensor schema version " + schemaVersion);
        }
        if (payload.length != ENCODED_LENGTH) {
            throw new IllegalArgumentException(
                    "sensor payload must be " + ENCODED_LENGTH + " byte, got " + payload.length);
        }
        int ordinal = payload[0];
        SensorMode[] modes = SensorMode.values();
        if (ordinal < 0 || ordinal >= modes.length) {
            throw new IllegalArgumentException("unknown sensor mode ordinal " + ordinal);
        }
        return new SensorExtension(typeId, modes[ordinal]);
    }
}
