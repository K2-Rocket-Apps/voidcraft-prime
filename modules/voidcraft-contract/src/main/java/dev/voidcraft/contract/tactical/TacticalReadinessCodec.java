package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The tactical readiness wire format: {@link TacticalReadinessProjection} to bytes and back.
 *
 * <p>Strict and bounded before it is trusting, on {@code ScienceProjectionCodec}'s rules: every
 * count is checked against the projection's own ceiling before anything is allocated, every enum
 * arrives as a range-checked ordinal, an optional code rides as zero-or-ordinal-plus-one, trailing
 * bytes are refused, and a value the wire width can carry but the record cannot hold is refused by
 * the record's own constructor rather than by this class. Every failure surfaces as one
 * {@link MalformedTacticalReadinessException}.
 */
public final class TacticalReadinessCodec {

    /** The format version this build writes, and the only one it reads. */
    public static final int VERSION = 1;

    /**
     * Encodes one report.
     *
     * @param report the report
     * @return the bytes
     */
    public byte[] encode(TacticalReadinessProjection report) {
        Objects.requireNonNull(report, "report");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeByte(report.weapons().size());
            out.writeShort(report.omittedWeapons());
            for (WeaponMountReadiness row : report.weapons()) {
                out.writeShort(row.slot());
                out.writeByte(row.kind().ordinal());
                writeOptionalOrdinal(out, row.blocking().map(Enum::ordinal));
                out.writeShort(row.capacitorPermille());
                out.writeShort(row.shotPermille());
                out.writeByte(row.power().ordinal());
                out.writeByte(row.alarm().ordinal());
                out.writeShort(row.heatPermille());
                out.writeShort(row.cooldownSeconds());
            }
            out.writeByte(report.launchers().size());
            out.writeShort(report.omittedLaunchers());
            for (LauncherReadiness row : report.launchers()) {
                out.writeShort(row.slot());
                out.writeByte(row.chambered().ordinal());
                writeOptionalOrdinal(out, row.blocking().map(Enum::ordinal));
                out.writeByte(row.power().ordinal());
                out.writeByte(row.alarm().ordinal());
                out.writeShort(row.heatPermille());
                out.writeShort(row.cooldownSeconds());
                out.writeBoolean(row.magazine().isPresent());
                if (row.magazine().isPresent()) {
                    MagazineReadiness magazine = row.magazine().get();
                    out.writeByte(magazine.loadedKind().ordinal());
                    out.writeByte(magazine.rounds());
                    out.writeByte(magazine.capacity());
                    out.writeShort(magazine.reloadSeconds());
                    out.writeBoolean(magazine.operational());
                }
            }
            out.writeByte(report.pointDefense().size());
            out.writeShort(report.omittedPointDefense());
            for (PointDefenseMountReadiness row : report.pointDefense()) {
                out.writeShort(row.slot());
                out.writeByte(row.mode().ordinal());
                out.writeBoolean(row.operational());
                out.writeBoolean(row.engaging());
                out.writeByte(row.power().ordinal());
                out.writeByte(row.alarm().ordinal());
                out.writeShort(row.heatPermille());
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * Decodes one report.
     *
     * @param data bytes from {@link #encode}
     * @return the report
     * @throws MalformedTacticalReadinessException the bytes are not a valid report
     */
    public TacticalReadinessProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != VERSION) {
                throw new IllegalArgumentException("unsupported tactical readiness version");
            }
            int weaponCount = requireCount(in.readUnsignedByte(), TacticalReadinessProjection.MAXIMUM_WEAPONS);
            int omittedWeapons = in.readUnsignedShort();
            List<WeaponMountReadiness> weapons = new ArrayList<>(weaponCount);
            for (int index = 0; index < weaponCount; index++) {
                weapons.add(new WeaponMountReadiness(
                        in.readUnsignedShort(),
                        constant(WeaponKind.values(), in.readUnsignedByte()),
                        optionalConstant(WeaponFaultCode.values(), in.readUnsignedByte()),
                        in.readUnsignedShort(),
                        in.readUnsignedShort(),
                        constant(PowerFeed.values(), in.readUnsignedByte()),
                        constant(ThermalAlarmLevel.values(), in.readUnsignedByte()),
                        in.readUnsignedShort(),
                        in.readUnsignedShort()));
            }
            int launcherCount =
                    requireCount(in.readUnsignedByte(), TacticalReadinessProjection.MAXIMUM_LAUNCHERS);
            int omittedLaunchers = in.readUnsignedShort();
            List<LauncherReadiness> launchers = new ArrayList<>(launcherCount);
            for (int index = 0; index < launcherCount; index++) {
                int slot = in.readUnsignedShort();
                MunitionKind chambered = constant(MunitionKind.values(), in.readUnsignedByte());
                Optional<LauncherFaultCode> blocking =
                        optionalConstant(LauncherFaultCode.values(), in.readUnsignedByte());
                PowerFeed power = constant(PowerFeed.values(), in.readUnsignedByte());
                ThermalAlarmLevel alarm = constant(ThermalAlarmLevel.values(), in.readUnsignedByte());
                int heat = in.readUnsignedShort();
                int cooldown = in.readUnsignedShort();
                Optional<MagazineReadiness> magazine = Optional.empty();
                if (readFlag(in)) {
                    magazine = Optional.of(new MagazineReadiness(
                            constant(MunitionKind.values(), in.readUnsignedByte()),
                            in.readUnsignedByte(),
                            in.readUnsignedByte(),
                            in.readUnsignedShort(),
                            readFlag(in)));
                }
                launchers.add(new LauncherReadiness(
                        slot, chambered, blocking, power, alarm, heat, cooldown, magazine));
            }
            int pointDefenseCount =
                    requireCount(in.readUnsignedByte(), TacticalReadinessProjection.MAXIMUM_POINT_DEFENSE);
            int omittedPointDefense = in.readUnsignedShort();
            List<PointDefenseMountReadiness> pointDefense = new ArrayList<>(pointDefenseCount);
            for (int index = 0; index < pointDefenseCount; index++) {
                pointDefense.add(new PointDefenseMountReadiness(
                        in.readUnsignedShort(),
                        constant(PointDefenseMode.values(), in.readUnsignedByte()),
                        readFlag(in),
                        readFlag(in),
                        constant(PowerFeed.values(), in.readUnsignedByte()),
                        constant(ThermalAlarmLevel.values(), in.readUnsignedByte()),
                        in.readUnsignedShort()));
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("payload carries trailing bytes");
            }
            return new TacticalReadinessProjection(
                    weapons, omittedWeapons, launchers, omittedLaunchers, pointDefense, omittedPointDefense);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedTacticalReadinessException("tactical readiness is not decodable", failure);
        }
    }

    private static void writeOptionalOrdinal(DataOutputStream out, Optional<Integer> ordinal) throws IOException {
        out.writeByte(ordinal.map(value -> value + 1).orElse(0));
    }

    private static int requireCount(int count, int cap) {
        if (count > cap) {
            throw new IllegalArgumentException("row count is outside the permitted range");
        }
        return count;
    }

    private static boolean readFlag(DataInputStream in) throws IOException {
        int flag = in.readUnsignedByte();
        if (flag > 1) {
            throw new IllegalArgumentException("a flag must be zero or one");
        }
        return flag == 1;
    }

    private static <T> T constant(T[] values, int ordinal) {
        if (ordinal >= values.length) {
            throw new IllegalArgumentException("unknown ordinal");
        }
        return values[ordinal];
    }

    private static <T> Optional<T> optionalConstant(T[] values, int encoded) {
        return encoded == 0 ? Optional.empty() : Optional.of(constant(values, encoded - 1));
    }
}
