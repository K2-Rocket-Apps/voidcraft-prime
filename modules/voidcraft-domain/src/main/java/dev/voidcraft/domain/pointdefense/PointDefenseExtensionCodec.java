package dev.voidcraft.domain.pointdefense;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Codec for {@link PointDefenseExtension}: schema 1 is fixed-width big-endian ints.
 *
 * <p>Like {@code LauncherExtensionCodec}, this codec serves exactly one component type, so it
 * takes no constructor argument and hardcodes {@link PointDefenseTypes#MOUNT}.
 */
public final class PointDefenseExtensionCodec implements ComponentExtensionCodec {

    private static final int LENGTH = Integer.BYTES * 4;

    @Override
    public ComponentTypeId typeId() {
        return PointDefenseTypes.MOUNT;
    }

    @Override
    public int schemaVersion() {
        return PointDefenseExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof PointDefenseExtension pointDefense)) {
            throw new IllegalArgumentException(
                    "not a point-defense extension: " + extension.getClass().getName());
        }
        ByteBuffer buffer = ByteBuffer.allocate(LENGTH);
        buffer.putInt(pointDefense.state().heat());
        buffer.putInt(pointDefense.state().cooldownRemainingTicks());
        buffer.putInt(alarmCode(pointDefense.state().alarmLevel()));
        buffer.putInt(modeCode(pointDefense.state().mode()));
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != PointDefenseExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported point-defense extension schema " + schemaVersion
                            + "; this codec reads version " + PointDefenseExtension.SCHEMA_VERSION);
        }
        if (payload.length != LENGTH) {
            throw new IllegalArgumentException(
                    "point-defense extension payload must be " + LENGTH + " bytes, got " + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        int heat = buffer.getInt();
        int cooldown = buffer.getInt();
        ThermalAlarmLevel alarm = alarmFor(buffer.getInt());
        PointDefenseMode mode = modeFor(buffer.getInt());
        return new PointDefenseExtension(
                PointDefenseTypes.MOUNT, new PointDefenseState(heat, cooldown, alarm, mode));
    }

    private static int modeCode(PointDefenseMode mode) {
        return switch (mode) {
            case OFF -> 0;
            case AUTO -> 1;
            case MANUAL -> 2;
        };
    }

    private static PointDefenseMode modeFor(int code) {
        return switch (code) {
            case 0 -> PointDefenseMode.OFF;
            case 1 -> PointDefenseMode.AUTO;
            case 2 -> PointDefenseMode.MANUAL;
            default -> throw new IllegalArgumentException("unknown point-defense mode code " + code);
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
