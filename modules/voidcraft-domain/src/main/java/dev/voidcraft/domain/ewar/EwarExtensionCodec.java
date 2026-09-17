package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import java.util.Objects;

/**
 * The wire and disk format for one electronic-warfare emitter's commanded mode.
 *
 * <p>One byte: the mode ordinal. Decoding is strict in the same way every other codec in this
 * repository is — an unknown schema version, a wrong length, or an out-of-range ordinal is a
 * refusal rather than a default, because an emitter silently restored to
 * {@link EwarMode#STANDBY} would be a ship that quietly stopped jamming after a restart and never
 * said so, and one silently restored to {@link EwarMode#BARRAGE} would be a ship radiating without
 * anybody having commanded it to.
 */
public final class EwarExtensionCodec implements ComponentExtensionCodec {

    private static final int ENCODED_LENGTH = 1;

    private final ComponentTypeId typeId;

    /**
     * @param typeId the emitter type this codec serves
     */
    public EwarExtensionCodec(ComponentTypeId typeId) {
        this.typeId = Objects.requireNonNull(typeId, "typeId");
    }

    @Override
    public ComponentTypeId typeId() {
        return typeId;
    }

    @Override
    public int schemaVersion() {
        return EwarExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof EwarExtension emitter)) {
            throw new IllegalArgumentException(
                    "expected an ewar extension, got " + extension.getClass().getName());
        }
        if (!emitter.typeId().equals(typeId)) {
            throw new IllegalArgumentException(
                    "extension type " + emitter.typeId() + " does not match codec type " + typeId);
        }
        return new byte[] {(byte) emitter.mode().ordinal()};
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != EwarExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported ewar schema version " + schemaVersion);
        }
        if (payload.length != ENCODED_LENGTH) {
            throw new IllegalArgumentException(
                    "ewar payload must be " + ENCODED_LENGTH + " byte, got " + payload.length);
        }
        int ordinal = payload[0];
        EwarMode[] modes = EwarMode.values();
        if (ordinal < 0 || ordinal >= modes.length) {
            throw new IllegalArgumentException("unknown ewar mode ordinal " + ordinal);
        }
        return new EwarExtension(typeId, modes[ordinal]);
    }
}
