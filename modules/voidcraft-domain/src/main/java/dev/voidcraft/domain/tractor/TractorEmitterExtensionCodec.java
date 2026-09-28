package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import java.nio.ByteBuffer;
import java.util.Objects;

/** Codec for {@link TractorEmitterExtension}: schema 1 is three fixed-width big-endian ints. */
public final class TractorEmitterExtensionCodec implements ComponentExtensionCodec {

    private static final int LENGTH = Integer.BYTES * 3;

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
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != TractorEmitterExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported tractor emitter extension schema " + schemaVersion
                    + "; this codec reads version " + TractorEmitterExtension.SCHEMA_VERSION);
        }
        if (payload.length != LENGTH) {
            throw new IllegalArgumentException(
                    "tractor emitter extension payload must be " + LENGTH + " bytes, got " + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        int strength = buffer.getInt();
        int heat = buffer.getInt();
        int tripped = buffer.getInt();
        if (tripped != 0 && tripped != 1) {
            throw new IllegalArgumentException("unknown tractor tripped flag " + tripped);
        }
        return new TractorEmitterExtension(typeId, strength, heat, tripped == 1);
    }
}
