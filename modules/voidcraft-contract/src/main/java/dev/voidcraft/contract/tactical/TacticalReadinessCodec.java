package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorCatchState;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import dev.voidcraft.model.tractor.TractorShipSettings;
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

    /**
     * The format version this build writes, and the only one it reads. Version 2 (Issue #272,
     * ADR-0071) is version 1 with one packed byte at the end of each mount row — class, sector and
     * whether it bears — and, after the point-defense rows, whether the seat holds a target and the
     * hull's bank rows. Version 3 (Issue #276, tractor T4) is version 2 with the tractor rows after the
     * bank rows: a count, an omitted count, how many of the omitted hold a hull, and per row five packed
     * bytes and, when the row names the seat's own contact, its token. A row's slot is its position.
     * Version 4 (ADR-0081, Issue #289) is version 3 with a sixth byte per tractor row — a tow length or the
     * distance to a dock — a third bit for what the beam is doing, so TOW and DOCK ride too, and in the fault
     * byte's spare bits whether a DOCK reports its craft docked and whether this seat's engage keys aim at its
     * designation. Version 5 (ADR-0174) widens the class to three bits for the two classes above capital: a
     * mount row's packed byte carries class 0-2, sector 3-5 and bearing 6; a bank's packed byte class 0-2 and
     * its hold 3-5; and a tractor row gains a seventh byte, its class, leaving bits 0-1 of its first byte zero.
     * Version 6 (tractor v2) is version 5 with up to twelve tractor rows and an optional tractor section after them:
     * each row's cycle ({@value #TRACTOR_CYCLE_BYTES} bytes: phase, percent, flags, group, heat as a short) in row
     * order, then the ship strip: her level, a count, and per listed ship its mode, state, how the seat knows her,
     * its last refusal plus one (zero for none) and, when the seat holds a contact on her, its token. The section is
     * written only when a row's cycle is not {@link TractorCycleReadiness#COLD} or the strip is not
     * {@link TractorShipReadiness#NONE}, and is announced by bit 1 of the target-known byte (bit 0 is the flag
     * itself), so a Tactical seat's report, which carries neither, is not one byte longer than version 5's: its
     * armament channel sits at ADR-0003's per-channel share to the byte. A v5 row's bytes are unchanged.
     * Version 7 (tractor v2, plan 6.2) is version 6 with the strip ending in her groups' rows: a count, and per group
     * {@value #TRACTOR_GROUP_BYTES} bytes (its number, how the seat knows her hull, force and need in kN as ints, sync
     * ticks) and, when the seat holds a contact on her, its token. A report with no tractor section is unchanged.
     * Version 8 (the owner's Aeternum bug, 1 January 2027) is version 7 with the strip ending in why this seat's
     * newest order on its designation was refused: its reason plus one (zero for none) and, for a reason, the nearest
     * emitter's distance and reach in whole metres as two unsigned shorts, then which refusal it is as a byte that
     * counts on and wraps, so the same refusal given again is new. A strip with no refusal is one byte longer than
     * v7's.
     */
    public static final int VERSION = 8;

    /** Bytes one tractor row's cycle takes in version 6's cycle section. */
    public static final int TRACTOR_CYCLE_BYTES = 6;

    /** Bytes the ship strip takes with nothing listed, no group and no refusal: the level, two counts, a reason. */
    public static final int TRACTOR_STRIP_BYTES = 4;

    /** Bytes a refusal's distance, reach and count take after its reason (version 8). */
    public static final int TRACTOR_REFUSAL_BYTES = 5;

    /** Bytes one group row takes in the strip before its optional token (version 7). */
    public static final int TRACTOR_GROUP_BYTES = 11;

    /** Bytes one listed ship takes in the strip before its optional token. */
    public static final int TRACTOR_CATCH_BYTES = 4;

    /** Bytes one bank row takes on the wire, fixed. */
    public static final int BANK_ROW_BYTES = 9;

    /** Bytes one tractor row takes on the wire before its optional contact token. */
    public static final int TRACTOR_ROW_BYTES = 7;

    /** The largest fault code a tractor row's fault byte carries in its low five bits, plus one. */
    private static final int TRACTOR_FAULT_MASK = 0x1F;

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
                out.writeByte(placement(row.grade(), row.sector(), row.bearing()));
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
                out.writeByte(placement(row.grade(), row.sector(), row.bearing()));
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
                out.writeByte(row.grade().ordinal());
            }
            boolean section = hasTractorSection(report);
            out.writeByte((report.targetKnown() ? 1 : 0) | (section ? TRACTOR_SECTION_BIT : 0));
            out.writeByte(report.banks().size());
            for (BankReadiness bank : report.banks()) {
                out.writeByte(bank.bank().index());
                out.writeByte(bank.mounts());
                out.writeByte(bank.ready());
                out.writeByte(bank.bearing());
                out.writeByte(bank.readyBearing());
                out.writeByte(bank.grade().ordinal() | bank.hold().ordinal() << 3);
                out.writeByte(bank.heatPermille() / TacticalReadinessProjection.DISPLAY_STEP_PERMILLE);
                out.writeByte(bank.cooldownSeconds());
                out.writeByte(bank.rounds());
            }
            out.writeByte(report.tractors().size());
            out.writeByte(report.omittedTractors());
            out.writeByte(report.omittedTractorsHolding());
            for (TractorEmitterReadiness row : report.tractors()) {
                writeTractor(out, row);
            }
            if (section) {
                writeTractorSection(out, report);
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /** Bit 1 of the target-known byte: version 6's tractor section follows the rows. */
    static final int TRACTOR_SECTION_BIT = 2;

    /** Whether the report carries anything version 6's tractor section holds: a live cycle or the strip. */
    private static boolean hasTractorSection(TacticalReadinessProjection report) {
        return !report.tractorShip().equals(TractorShipReadiness.NONE)
                || report.tractors().stream().anyMatch(row -> !row.cycle().equals(TractorCycleReadiness.COLD));
    }

    private static void writeTractorSection(DataOutputStream out, TacticalReadinessProjection report)
            throws IOException {
        for (TractorEmitterReadiness row : report.tractors()) {
            TractorCycleReadiness cycle = row.cycle();
            out.writeByte(cycle.phase().ordinal());
            out.writeByte(cycle.progressPercent());
            out.writeByte(cycle.flags());
            out.writeByte(cycle.groupId());
            out.writeShort(cycle.heat());
        }
        TractorShipReadiness strip = report.tractorShip();
        out.writeByte(strip.level().ordinal());
        out.writeByte(strip.catches().size());
        for (TractorCatchReadiness listed : strip.catches()) {
            out.writeByte(listed.mode().ordinal());
            out.writeByte(listed.state().ordinal());
            out.writeByte(listed.relation().ordinal());
            out.writeByte(listed.lastRefusal().map(code -> code.ordinal() + 1).orElse(0));
            if (listed.contact().isPresent()) {
                out.writeLong(listed.contact().get().value());
            }
        }
        out.writeByte(strip.groups().size());
        for (TractorGroupReadiness group : strip.groups()) {
            out.writeByte(group.id());
            out.writeByte(group.relation().ordinal());
            out.writeInt(group.forceKilonewtons());
            out.writeInt(group.needKilonewtons());
            out.writeByte(group.syncTicks());
            if (group.contact().isPresent()) {
                out.writeLong(group.contact().get().value());
            }
        }
        out.writeByte(strip.refusal().map(refusal -> refusal.reason().ordinal() + 1).orElse(0));
        if (strip.refusal().isPresent()) {
            out.writeShort(strip.refusal().get().metres());
            out.writeShort(strip.refusal().get().reachMetres());
            out.writeByte(strip.refusal().get().count());
        }
    }

    /** Reads the tractor section into the rows' cycles; returns the strip. */
    private static TractorShipReadiness readTractorSection(DataInputStream in, List<TractorEmitterReadiness> tractors)
            throws IOException {
        for (int index = 0; index < tractors.size(); index++) {
            TractorEmitterPhase phase = constant(TractorEmitterPhase.values(), in.readUnsignedByte());
            int percent = in.readUnsignedByte();
            int flags = in.readUnsignedByte();
            int group = in.readUnsignedByte();
            int heat = in.readUnsignedShort();
            tractors.set(index, tractors.get(index).withCycle(
                    new TractorCycleReadiness(phase, percent, flags, group, heat)));
        }
        TractorAutoLevel level = constant(TractorAutoLevel.values(), in.readUnsignedByte());
        int listedCount = requireCount(in.readUnsignedByte(), TractorShipSettings.MAXIMUM_CATCHES);
        List<TractorCatchReadiness> catches = new ArrayList<>(listedCount);
        for (int index = 0; index < listedCount; index++) {
            TractorMode mode = constant(TractorMode.values(), in.readUnsignedByte());
            TractorCatchState state = constant(TractorCatchState.values(), in.readUnsignedByte());
            FireTargetRelation relation = constant(FireTargetRelation.values(), in.readUnsignedByte());
            Optional<TractorFaultCode> refusal = optionalConstant(TractorFaultCode.values(), in.readUnsignedByte());
            boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
            Optional<ContactToken> contact = named ? Optional.of(new ContactToken(in.readLong())) : Optional.empty();
            catches.add(new TractorCatchReadiness(index + 1, mode, state, relation, contact, refusal));
        }
        int groupCount = requireCount(in.readUnsignedByte(), TractorGroupReadiness.MAXIMUM_GROUPS);
        List<TractorGroupReadiness> groups = new ArrayList<>(groupCount);
        for (int index = 0; index < groupCount; index++) {
            int id = in.readUnsignedByte();
            FireTargetRelation relation = constant(FireTargetRelation.values(), in.readUnsignedByte());
            int force = in.readInt();
            int need = in.readInt();
            int sync = in.readUnsignedByte();
            boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
            Optional<ContactToken> contact = named ? Optional.of(new ContactToken(in.readLong())) : Optional.empty();
            groups.add(new TractorGroupReadiness(id, relation, contact, force, need, sync));
        }
        Optional<TractorOrderRefusal.Reason> reason =
                optionalConstant(TractorOrderRefusal.Reason.values(), in.readUnsignedByte());
        Optional<TractorOrderRefusal> refusal = reason.isEmpty() ? Optional.empty()
                : Optional.of(new TractorOrderRefusal(reason.get(), in.readUnsignedShort(), in.readUnsignedShort(),
                        in.readUnsignedByte()));
        return new TractorShipReadiness(level, catches, groups, refusal);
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
                int slot = in.readUnsignedShort();
                WeaponKind kind = constant(WeaponKind.values(), in.readUnsignedByte());
                Optional<WeaponFaultCode> blocking = optionalConstant(WeaponFaultCode.values(), in.readUnsignedByte());
                int capacitor = in.readUnsignedShort();
                int shot = in.readUnsignedShort();
                PowerFeed power = constant(PowerFeed.values(), in.readUnsignedByte());
                ThermalAlarmLevel alarm = constant(ThermalAlarmLevel.values(), in.readUnsignedByte());
                int heat = in.readUnsignedShort();
                int cooldown = in.readUnsignedShort();
                int placed = in.readUnsignedByte();
                weapons.add(new WeaponMountReadiness(slot, kind, blocking, capacitor, shot, power, alarm, heat,
                        cooldown, gradeOf(placed), sectorOf(placed), bearingOf(placed)));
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
                int placed = in.readUnsignedByte();
                launchers.add(new LauncherReadiness(slot, chambered, blocking, power, alarm, heat, cooldown, magazine,
                        gradeOf(placed), sectorOf(placed), bearingOf(placed)));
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
                        in.readUnsignedShort(),
                        constant(ComponentGrade.values(), in.readUnsignedByte())));
            }
            int known = in.readUnsignedByte();
            if ((known & ~(1 | TRACTOR_SECTION_BIT)) != 0) {
                throw new IllegalArgumentException("target-known byte " + known + " carries unknown bits");
            }
            boolean targetKnown = (known & 1) != 0;
            boolean section = (known & TRACTOR_SECTION_BIT) != 0;
            int bankCount = requireCount(in.readUnsignedByte(), WeaponBank.COUNT);
            List<BankReadiness> banks = new ArrayList<>(bankCount);
            for (int index = 0; index < bankCount; index++) {
                WeaponBank bank = WeaponBank.ofIndex(in.readUnsignedByte());
                int mounts = in.readUnsignedByte();
                int ready = in.readUnsignedByte();
                int bearing = in.readUnsignedByte();
                int readyBearing = in.readUnsignedByte();
                int packed = in.readUnsignedByte();
                if (packed >>> 6 != 0) {
                    throw new IllegalArgumentException("a bank's packed byte carries unknown bits");
                }
                banks.add(new BankReadiness(bank, mounts, ready, bearing, readyBearing,
                        constant(ComponentGrade.values(), packed & 0x7),
                        constant(BankHold.values(), packed >>> 3),
                        in.readUnsignedByte() * TacticalReadinessProjection.DISPLAY_STEP_PERMILLE,
                        in.readUnsignedByte(),
                        in.readUnsignedByte()));
            }
            int tractorCount = requireCount(in.readUnsignedByte(), TacticalReadinessProjection.MAXIMUM_TRACTORS);
            int omittedTractors = in.readUnsignedByte();
            int omittedTractorsHolding = in.readUnsignedByte();
            List<TractorEmitterReadiness> tractors = new ArrayList<>(tractorCount);
            for (int index = 0; index < tractorCount; index++) {
                tractors.add(readTractor(in, index + 1));
            }
            TractorShipReadiness strip = section ? readTractorSection(in, tractors) : TractorShipReadiness.NONE;
            if (in.read() != -1) {
                throw new IllegalArgumentException("payload carries trailing bytes");
            }
            return new TacticalReadinessProjection(weapons, omittedWeapons, launchers, omittedLaunchers,
                    pointDefense, omittedPointDefense, targetKnown, banks, tractors, omittedTractors,
                    omittedTractorsHolding, strip);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedTacticalReadinessException("tactical readiness is not decodable", failure);
        }
    }

    /**
     * One tractor row: class in bits 0-1 of the first byte, operational 2, engaging 3, the low two bits of
     * what its beam is doing 4-5 and its power feed 6-7; its strength in tens of permille in bits 0-6 of the
     * second byte and the high bit of what its beam is doing in bit 7 — none, or the mode's ordinal plus one,
     * so hold, pull, push, tow, dock; its heat alarm in bits 0-1 of the third byte, how the seat knows the
     * held hull 2-3 and its strain in tenths 4-7; the beam's length in metres; the last fault in bits 0-4 of
     * the fifth byte, zero for none, docked in bit 5 and the seat's aim in bit 6; the tow length or distance
     * to the dock in metres; then the seat's own token for the held hull when the row names one.
     */
    private static void writeTractor(DataOutputStream out, TractorEmitterReadiness row) throws IOException {
        int mode = row.linkMode().map(value -> value.ordinal() + 1).orElse(0);
        out.writeByte((row.operational() ? 1 << 2 : 0) | (row.engaging() ? 1 << 3 : 0)
                | (mode & 0x3) << 4 | row.power().ordinal() << 6);
        out.writeByte(row.strengthPermille() / TractorEmitterReadiness.STRENGTH_STEP_PERMILLE | (mode >>> 2) << 7);
        out.writeByte(row.alarm().ordinal() | row.relation().ordinal() << 2
                | row.strainPermille() / TractorEmitterReadiness.STRAIN_STEP_PERMILLE << 4);
        out.writeByte(row.beamMetres());
        int fault = row.lastFault().map(value -> value.ordinal() + 1).orElse(0);
        out.writeByte(fault | (row.docked() ? 1 << 5 : 0) | (row.aimsAtDesignation() ? 1 << 6 : 0));
        out.writeByte(row.towMetres());
        out.writeByte(row.grade().ordinal());
        if (row.contact().isPresent()) {
            out.writeLong(row.contact().get().value());
        }
    }

    private static TractorEmitterReadiness readTractor(DataInputStream in, int slot) throws IOException {
        int state = in.readUnsignedByte();
        if ((state & 0x3) != 0) {
            throw new IllegalArgumentException("a tractor's state byte carries unknown bits");
        }
        int strengthByte = in.readUnsignedByte();
        int mode = (state >>> 4) & 0x3 | (strengthByte >>> 7) << 2;
        Optional<TractorMode> linkMode = optionalConstant(TractorMode.values(), mode);
        PowerFeed power = constant(PowerFeed.values(), state >>> 6);
        int strength = strengthByte & 0x7F;
        if (strength > 1000 / TractorEmitterReadiness.STRENGTH_STEP_PERMILLE) {
            throw new IllegalArgumentException("a tractor's strength is out of range");
        }
        int packed = in.readUnsignedByte();
        ThermalAlarmLevel alarm = constant(ThermalAlarmLevel.values(), packed & 0x3);
        FireTargetRelation relation = constant(FireTargetRelation.values(), (packed >>> 2) & 0x3);
        int strain = packed >>> 4;
        int metres = in.readUnsignedByte();
        int faultByte = in.readUnsignedByte();
        if (faultByte >>> 7 != 0) {
            throw new IllegalArgumentException("a tractor's fault byte carries an unknown bit");
        }
        Optional<TractorFaultCode> lastFault =
                optionalConstant(TractorFaultCode.values(), faultByte & TRACTOR_FAULT_MASK);
        int towMetres = in.readUnsignedByte();
        ComponentGrade grade = constant(ComponentGrade.values(), in.readUnsignedByte());
        boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
        Optional<ContactToken> contact = named ? Optional.of(new ContactToken(in.readLong())) : Optional.empty();
        return new TractorEmitterReadiness(slot, grade, (state & 1 << 2) != 0, (state & 1 << 3) != 0, linkMode,
                strength * TractorEmitterReadiness.STRENGTH_STEP_PERMILLE, power, alarm, relation, contact, metres,
                strain * TractorEmitterReadiness.STRAIN_STEP_PERMILLE, lastFault, (faultByte & 1 << 6) != 0,
                towMetres, (faultByte & 1 << 5) != 0);
    }

    /** A mount row's class, sector and bearing flag in one byte: class in bits 0-2, sector 3-5, bearing 6. */
    private static int placement(ComponentGrade grade, BankSector sector, boolean bearing) {
        return grade.ordinal() | sector.ordinal() << 3 | (bearing ? 1 << 6 : 0);
    }

    private static ComponentGrade gradeOf(int placed) {
        if (placed >>> 7 != 0) {
            throw new IllegalArgumentException("a mount's packed byte carries unknown bits");
        }
        return constant(ComponentGrade.values(), placed & 0x7);
    }

    private static BankSector sectorOf(int placed) {
        return constant(BankSector.values(), (placed >>> 3) & 0x7);
    }

    private static boolean bearingOf(int placed) {
        return (placed & 1 << 6) != 0;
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
