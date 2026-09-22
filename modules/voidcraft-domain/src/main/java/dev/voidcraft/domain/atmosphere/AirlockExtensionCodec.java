package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;

/**
 * Codec for {@link AirlockExtension}. Four bytes: phase, side, and a big-endian unsigned short.
 *
 * <p>Unknown phase or side bytes are refused rather than defaulted, for the same reason
 * {@link DoorExtensionCodec} refuses an unknown door byte: guessing here would decide whether a
 * hull is sealed, and a stored payload this codec cannot read is a corruption to report, not a
 * lock to silently park.
 */
public final class AirlockExtensionCodec implements ComponentExtensionCodec {

    private static final int PAYLOAD_BYTES = 4;

    @Override
    public ComponentTypeId typeId() {
        return AtmosphereTypes.AIRLOCK_CONTROLLER;
    }

    @Override
    public int schemaVersion() {
        return AirlockExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof AirlockExtension airlock)) {
            throw new IllegalArgumentException(
                    "not an airlock extension: " + extension.getClass().getName());
        }
        int ticks = airlock.ticksInPhase();
        return new byte[] {
            (byte) airlock.phase().ordinal(),
            (byte) airlock.target().ordinal(),
            (byte) ((ticks >>> 8) & 0xFF),
            (byte) (ticks & 0xFF),
        };
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != AirlockExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported airlock extension schema " + schemaVersion
                            + "; this codec reads version " + AirlockExtension.SCHEMA_VERSION);
        }
        if (payload.length != PAYLOAD_BYTES) {
            throw new IllegalArgumentException(
                    "airlock extension payload must be " + PAYLOAD_BYTES + " bytes, got "
                            + payload.length);
        }
        int phase = Byte.toUnsignedInt(payload[0]);
        if (phase >= AirlockPhase.values().length) {
            throw new IllegalArgumentException("unknown airlock phase byte " + phase);
        }
        int side = Byte.toUnsignedInt(payload[1]);
        if (side >= AirlockSide.values().length) {
            throw new IllegalArgumentException("unknown airlock side byte " + side);
        }
        int ticks = (Byte.toUnsignedInt(payload[2]) << 8) | Byte.toUnsignedInt(payload[3]);
        return new AirlockExtension(
                AirlockPhase.values()[phase], AirlockSide.values()[side], ticks);
    }
}
