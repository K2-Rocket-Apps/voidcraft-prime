package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.nio.ByteBuffer;
import java.util.Objects;

/** Codec for {@link WeaponExtension}: schema 1 is fixed-width big-endian ints. */
public final class WeaponExtensionCodec implements ComponentExtensionCodec {

    private static final int LENGTH = Integer.BYTES * 6;

    private final ComponentTypeId typeId;

    public WeaponExtensionCodec(ComponentTypeId typeId) {
        this.typeId = Objects.requireNonNull(typeId, "typeId");
        if (!WeaponTypes.isMountType(typeId)) {
            throw new IllegalArgumentException(typeId + " is not a weapon mount type");
        }
    }

    @Override
    public ComponentTypeId typeId() {
        return typeId;
    }

    @Override
    public int schemaVersion() {
        return WeaponExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof WeaponExtension weapon)) {
            throw new IllegalArgumentException("not a weapon extension: " + extension.getClass().getName());
        }
        ByteBuffer buffer = ByteBuffer.allocate(LENGTH);
        buffer.putInt(kindCode(weapon.kind()));
        buffer.putInt(weapon.frequencyDeciGhz());
        buffer.putInt(weapon.state().capacitorCharge());
        buffer.putInt(weapon.state().heat());
        buffer.putInt(weapon.state().cooldownRemainingTicks());
        buffer.putInt(alarmCode(weapon.state().alarmLevel()));
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != WeaponExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported weapon extension schema " + schemaVersion
                            + "; this codec reads version " + WeaponExtension.SCHEMA_VERSION);
        }
        if (payload.length != LENGTH) {
            throw new IllegalArgumentException(
                    "weapon extension payload must be " + LENGTH + " bytes, got " + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        WeaponKind kind = kindFor(buffer.getInt());
        int frequencyDeciGhz = buffer.getInt();
        int charge = buffer.getInt();
        int heat = buffer.getInt();
        int cooldown = buffer.getInt();
        ThermalAlarmLevel alarm = alarmFor(buffer.getInt());
        return new WeaponExtension(typeId, kind, frequencyDeciGhz, new WeaponState(charge, heat, cooldown, alarm));
    }

    private static int kindCode(WeaponKind kind) {
        return switch (kind) {
            case BEAM -> 0;
            case SPINAL -> 1;
            case PHASER_ARRAY -> 2;
            case NULLSTAR -> 3;
            case FLAK -> 4;
        };
    }

    private static WeaponKind kindFor(int code) {
        return switch (code) {
            case 0 -> WeaponKind.BEAM;
            case 1 -> WeaponKind.SPINAL;
            case 2 -> WeaponKind.PHASER_ARRAY;
            case 3 -> WeaponKind.NULLSTAR;
            case 4 -> WeaponKind.FLAK;
            default -> throw new IllegalArgumentException("unknown weapon kind code " + code);
        };
    }

    private static int alarmCode(ThermalAlarmLevel alarm) {
        return switch (alarm) {
            case NOMINAL -> 0;
            case WARNING -> 1;
            case CRITICAL -> 2;
            case DAMAGING -> 3;
        };
    }

    private static ThermalAlarmLevel alarmFor(int code) {
        return switch (code) {
            case 0 -> ThermalAlarmLevel.NOMINAL;
            case 1 -> ThermalAlarmLevel.WARNING;
            case 2 -> ThermalAlarmLevel.CRITICAL;
            case 3 -> ThermalAlarmLevel.DAMAGING;
            default -> throw new IllegalArgumentException("unknown thermal alarm code " + code);
        };
    }
}
