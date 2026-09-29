package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Codec for {@link TractorEmitterExtension}. Schema 2 (ADR-0081) is four fixed-width big-endian ints —
 * strength, heat, tripped, tow length in decimetres. Schema 1 (ADR-0072) is the first three, and decodes
 * with no tow length set; it is re-saved at 2.
 */
public final class TractorEmitterExtensionCodec implements ComponentExtensionCodec {

    private static final int VERSION_1_LENGTH = Integer.BYTES * 3;
    private static final int LENGTH = Integer.BYTES * 4;

    private final ComponentTypeId typeId;

    /**
     * @param typeId a tractor emitter type
     */
    public TractorEmitterExtensionCodec(ComponentTypeId typeId) {
        this.typeId = Objects.requireNonNull(typeId, "typeId");
        if (!TractorTypes.isEmitter(typeId)) {
            throw new IllegalArgumentException(typeId + " is not a tractor emitter type");
        }
    }

    @Override
    public ComponentTypeId typeId() {
        return typeId;
    }

    @Override
    public int schemaVersion() {
        return TractorEmitterExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof TractorEmitterExtension emitter)) {
            throw new IllegalArgumentException("not a tractor emitter extension: " + extension.getClass().getName());
        }
        ByteBuffer buffer = ByteBuffer.allocate(LENGTH);
        buffer.putInt(emitter.strengthPermille());
        buffer.putInt(emitter.heat());
        buffer.putInt(emitter.tripped() ? 1 : 0);
        buffer.putInt(emitter.towLengthDecimetres());
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != 1 && schemaVersion != TractorEmitterExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported tractor emitter extension schema " + schemaVersion
                    + "; this codec reads versions 1 and " + TractorEmitterExtension.SCHEMA_VERSION);
        }
        int expected = schemaVersion == 1 ? VERSION_1_LENGTH : LENGTH;
        if (payload.length != expected) {
            throw new IllegalArgumentException("tractor emitter extension schema " + schemaVersion + " payload must be "
                    + expected + " bytes, got " + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        int strength = buffer.getInt();
        int heat = buffer.getInt();
        int tripped = buffer.getInt();
        if (tripped != 0 && tripped != 1) {
            throw new IllegalArgumentException("unknown tractor tripped flag " + tripped);
        }
        int towLength = schemaVersion == 1 ? 0 : buffer.getInt();
        return new TractorEmitterExtension(typeId, strength, heat, tripped == 1, towLength);
    }
}
