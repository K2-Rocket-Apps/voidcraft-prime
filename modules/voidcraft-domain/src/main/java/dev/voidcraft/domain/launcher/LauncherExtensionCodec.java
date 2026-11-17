package dev.voidcraft.domain.launcher;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import java.nio.ByteBuffer;
import java.util.Objects;

/**
 * Codec for {@link LauncherExtension}: fixed-width big-endian ints. Schema 1 is the munition kind,
 * heat, cooldown and alarm; schema 2 adds the {@code powered} flag (Issue #239). A schema 1 payload
 * is still read, as an unpowered tube, which the next allocation serves again.
 *
 * <p>Unlike {@code WeaponExtensionCodec}, which serves two mount types (beam and spinal) and so
 * takes the type id as a constructor argument to validate against, this codec serves exactly one
 * type — there is only ever one valid {@link ComponentTypeId} for it to be constructed with, so a
 * constructor parameter would have nothing to validate against. It takes no arguments and hardcodes
 * {@link LauncherTypes#LAUNCHER_MOUNT} instead.
 */
public final class LauncherExtensionCodec implements ComponentExtensionCodec {

    private static final int VERSION_1_LENGTH = Integer.BYTES * 4;
    private static final int LENGTH = Integer.BYTES * 5;

    @Override
    public ComponentTypeId typeId() {
        return LauncherTypes.LAUNCHER_MOUNT;
    }

    @Override
    public int schemaVersion() {
        return LauncherExtension.SCHEMA_VERSION;
    }

    @Override
    public byte[] encode(ComponentExtension extension) {
        Objects.requireNonNull(extension, "extension");
        if (!(extension instanceof LauncherExtension launcher)) {
            throw new IllegalArgumentException("not a launcher extension: " + extension.getClass().getName());
        }
        ByteBuffer buffer = ByteBuffer.allocate(LENGTH);
        buffer.putInt(kindCode(launcher.chamberedKind()));
        buffer.putInt(launcher.state().heat());
        buffer.putInt(launcher.state().cooldownRemainingTicks());
        buffer.putInt(alarmCode(launcher.state().alarmLevel()));
        buffer.putInt(launcher.state().powered() ? 1 : 0);
        return buffer.array();
    }

    @Override
    public ComponentExtension decode(byte[] payload, int schemaVersion) {
        Objects.requireNonNull(payload, "payload");
        if (schemaVersion != 1 && schemaVersion != LauncherExtension.SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "unsupported launcher extension schema " + schemaVersion
                            + "; this codec reads versions 1 and " + LauncherExtension.SCHEMA_VERSION);
        }
        int expected = schemaVersion == 1 ? VERSION_1_LENGTH : LENGTH;
        if (payload.length != expected) {
            throw new IllegalArgumentException("launcher extension schema " + schemaVersion
                    + " payload must be " + expected + " bytes, got " + payload.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        MunitionKind kind = kindFor(buffer.getInt());
        int heat = buffer.getInt();
        int cooldown = buffer.getInt();
        ThermalAlarmLevel alarm = alarmFor(buffer.getInt());
        boolean powered = false;
        if (schemaVersion != 1) {
            int flag = buffer.getInt();
            if (flag != 0 && flag != 1) {
                throw new IllegalArgumentException("unknown launcher powered flag " + flag);
            }
            powered = flag == 1;
        }
        return new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, kind,
                new LauncherState(heat, cooldown, alarm, powered));
    }

    private static int kindCode(MunitionKind kind) {
        return switch (kind) {
            case TORPEDO -> 0;
            case MISSILE -> 1;
            case NULLSTAR -> throw new IllegalArgumentException(
                    "a Nullstar is fired by a weapon mount and never encoded here");
            case FLAK -> throw new IllegalArgumentException(
                    "a flak shell is fired by a weapon mount and never encoded here");
        };
    }

    private static MunitionKind kindFor(int code) {
        return switch (code) {
            case 0 -> MunitionKind.TORPEDO;
            case 1 -> MunitionKind.MISSILE;
            default -> throw new IllegalArgumentException("unknown munition kind code " + code);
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
