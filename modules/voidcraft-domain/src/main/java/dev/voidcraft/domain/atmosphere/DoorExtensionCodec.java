package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;

/**
 * Codec for {@link DoorExtension}. Schema 1's single position byte migrates to the equivalent
 * manual policy; schema 2 stores position and policy. Unknown bytes are refused because guessing
 * here would decide whether a room is sealed.
 */
public final class DoorExtensionCodec implements ComponentExtensionCodec {

    private static final byte CLOSED = 0;
    private static final byte OPEN = 1;

    private final ComponentTypeId owner;

    public DoorExtensionCodec() {
        this(AtmosphereTypes.DOOR);
    }

    public DoorExtensionCodec(ComponentTypeId owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
    }

    @Override
    public ComponentTypeId typeId() {
        return owner;
    }

    @Override
    public int schemaVersion() {
        return DoorExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof DoorExtension door) || !owner.equals(door.typeId())) {
            throw new IllegalArgumentException(
                    "not a door extension: " + extension.getClass().getName());
        }
        return new byte[] {door.open() ? OPEN : CLOSED, (byte) door.controlMode().ordinal()};
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != 1 && schemaVersion != DoorExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported door extension schema " + schemaVersion
                            + "; this codec reads versions 1 and " + DoorExtension.SCHEMA_VERSION);
        }
        int expected = schemaVersion == 1 ? 1 : 2;
        if (payload.length != expected) {
            throw new IllegalArgumentException(
                    "door extension schema " + schemaVersion + " payload must be "
                            + expected + " byte(s), got " + payload.length);
        }
        byte state = payload[0];
        if (state != OPEN && state != CLOSED) {
            throw new IllegalArgumentException("unknown door state byte " + state);
        }
        boolean open = state == OPEN;
        if (schemaVersion == 1) {
            return new DoorExtension(
                    open, open ? DoorControlMode.MANUAL_OPEN : DoorControlMode.MANUAL_CLOSED, owner);
        }
        int mode = Byte.toUnsignedInt(payload[1]);
        if (mode >= DoorControlMode.values().length) {
            throw new IllegalArgumentException("unknown door control-mode byte " + mode);
        }
        return new DoorExtension(open, DoorControlMode.values()[mode], owner);
    }
}
