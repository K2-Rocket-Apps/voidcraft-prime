package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.transporter.InhibitorMode;
import java.util.Objects;

/**
 * Codec for {@link InhibitorExtension}: one byte, the mode's ordinal. An unknown byte is refused rather than guessed,
 * since a guess would decide whether a room is protected.
 */
public final class InhibitorExtensionCodec implements ComponentExtensionCodec {

    @Override
    public ComponentTypeId typeId() {
        return TransporterTypes.INHIBITOR;
    }

    @Override
    public int schemaVersion() {
        return InhibitorExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof InhibitorExtension inhibitor)) {
            throw new IllegalArgumentException("not an inhibitor extension: " + extension.getClass().getName());
        }
        return new byte[] {(byte) inhibitor.mode().ordinal()};
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != InhibitorExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported inhibitor extension schema " + schemaVersion
                    + "; this codec reads version " + InhibitorExtension.SCHEMA_VERSION);
        }
        if (payload.length != 1) {
            throw new IllegalArgumentException("an inhibitor extension is one byte, got " + payload.length);
        }
        int mode = Byte.toUnsignedInt(payload[0]);
        if (mode >= InhibitorMode.values().length) {
            throw new IllegalArgumentException("unknown inhibitor mode byte " + mode);
        }
        return new InhibitorExtension(InhibitorMode.values()[mode]);
    }
}
