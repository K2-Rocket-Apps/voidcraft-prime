package dev.voidcraft.adapter.fabric.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeReadoutPacket;
import dev.voidcraft.adapter.fabric.sensor.ScienceReportPacket;
import dev.voidcraft.adapter.fabric.tactical.TacticalReadinessPacket;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalWirePage;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162's bandwidth measurement: everything a Tactical seat is sent, at its largest, measured
 * as real encoded packets and held to ADR-0003's per-observer budgets.
 *
 * <p>A Tactical seat receives three channels. Each is measured at the widest the contract lets a
 * Tactical seat receive — not a typical tick:
 *
 * <ul>
 *   <li>{@code voidcraft:science_report}: a full contact list at the tier's
 *       {@link KnowledgeBudget#maximumContacts()} with its {@link KnowledgeBudget#maximumDeepContacts()}
 *       analysed, every contact saturated with every field a {@code SHIELDS}+{@code WEAPONS} role
 *       can be disclosed at its depth, to every field's entry cap, at the widest values each shape
 *       can carry; plus {@link LockProjection#MAXIMUM_PER_OBSERVER} locks, a subsystem solution and
 *       the point-defense counts.
 *   <li>{@code voidcraft:bridge_readout}: the widest readout a Tactical seat can be sent — every
 *       alert at the widest cause key, a full crew roster at the role and name caps, a control
 *       lease, and all six shield regions.
 *   <li>{@code voidcraft:tactical_readiness}: a full weapon complement — every list at its ceiling
 *       and every launcher with a magazine — in version 2's widest shape (Issue #272, ADR-0071): a
 *       seat holding a target, every row bearing, and all 24 weapon banks reported; and version 4's
 *       two widest tractor rows (Issue #289, ADR-0081).
 * </ul>
 *
 * <p>The tick check follows the composition root's sequencing: Science publishes first and the
 * other two hold back a tick for any seat it just sent to, so one tick carries the Science report or
 * the other two, never all three. The settled rate is a seat whose contacts are only ageing, which
 * {@code ScienceReportCadence} refreshes once a second; it is held to the tier's mean. The engaged
 * figure assumes every gate opens every interval with the widest payloads, which no real engagement
 * sustains; it is printed as an upper bound and compared with p95 in ADR-0050 rather than asserted,
 * because at the widest it does not fit and that is recorded there as a follow-up, not hidden here.
 */
class TacticalBandwidthBudgetTest {

    private static final int TICK_CEILING_BYTES = 16 * 1024;
    private static final int TICKS_PER_SECOND = 20;
    private static final int GATED_SENDS_PER_SECOND =
            TICKS_PER_SECOND / BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS;
    private static final int DRIFT_SENDS_PER_SECOND =
            TICKS_PER_SECOND / BridgeReadoutCadence.SCIENCE_DRIFT_REFRESH_TICKS;
    private static final Set<CommandDomain> TACTICAL = Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS);
    private static final StationRole WIDEST_ROLE = new StationRole("n".repeat(64), "a".repeat(64));
    private static final String WIDEST_NAME = "n".repeat(BridgeReadoutPacket.MAX_NAME_CHARS);

    /** ADR-0003 D5's per-observer budgets, bytes. */
    private record Tier(KnowledgeBudget knowledge, int meanPerSecond, int p95PerSecond) {
    }

    private static final List<Tier> TIERS = List.of(
            // ADR-0191: the patrol Tactical observer receives the same deep fields as Science.
            new Tier(KnowledgeBudget.PATROL, 12 * 1024, 24 * 1024),
            new Tier(KnowledgeBudget.CAPITAL, 24 * 1024, 64 * 1024));

    @Test
    @DisplayName("a Tactical seat's three channels at their widest stay inside ADR-0003's tick ceiling and means")
    void tacticalSeatFitsTheBudgets() {
        int widestReadout = bridgeReadoutBytes(true);
        int tacticalReadout = bridgeReadoutBytes(false);
        int readiness = readinessBytes();
        for (Tier tier : TIERS) {
            int science = scienceBytes(tier.knowledge());
            // The composition root publishes Science first and holds a seat's readout and armament
            // report back a tick when it has just been sent one, so one tick carries one or the other.
            int worstTick = Math.max(science, widestReadout + readiness);
            int unsequencedTick = science + widestReadout + readiness;
            // Settled: contacts only ageing, nothing else moving. Science refreshes once a second.
            int settled = science * DRIFT_SENDS_PER_SECOND;
            // A bounded change burst can run for several seconds on a large ship. One map slice
            // or one subsystem page, plus even a full fleet update, fits beside the refresh.
            int map = Math.max(1837, 14 + 17 * TacticalWirePage.LIMIT);
            assertTrue(settled + map + 163 < tier.meanPerSecond());
            // Engaged: every gate open every interval, with the realistic Tactical readout.
            int engaged = (science + tacticalReadout + readiness) * GATED_SENDS_PER_SECOND;
            int readinessMax = readiness * GATED_SENDS_PER_SECOND;
            System.out.println(String.format(Locale.ROOT,
                    "issue-162 network tier=%s contacts=%d deep=%d scienceBytes=%d widestReadoutBytes=%d"
                            + " tacticalReadoutBytes=%d readinessBytes=%d worstTickBytes=%d unsequencedTickBytes=%d"
                            + " tickCeiling=%d settledBytesPerSecond=%d mean=%d engagedUpperBoundBytesPerSecond=%d"
                            + " p95=%d readinessMaxBytesPerSecond=%d ungatedScienceBytesPerSecond=%d",
                    tier.knowledge().tierId(), tier.knowledge().maximumContacts(),
                    tier.knowledge().maximumDeepContacts(), science, widestReadout, tacticalReadout, readiness,
                    worstTick, unsequencedTick, TICK_CEILING_BYTES, settled, tier.meanPerSecond(), engaged,
                    tier.p95PerSecond(), readinessMax, science * TICKS_PER_SECOND));
            assertTrue(worstTick < TICK_CEILING_BYTES,
                    tier.knowledge().tierId() + ": worst single tick is " + worstTick + " B");
            assertTrue(settled < tier.meanPerSecond(),
                    tier.knowledge().tierId() + ": a settled seat costs " + settled + " B/s");
            int readinessLimit = tier.knowledge() == KnowledgeBudget.PATROL ? 4096 : 12 * 1024;
            assertTrue(readinessMax < readinessLimit,
                    tier.knowledge().tierId() + ": the armament channel alone costs up to " + readinessMax + " B/s");
        }
    }

    // ------------------------------------------------------------------------------- science

    @Test
    void wireLabelsAreBoundToTheCurrentDeepSolutionAndRevision() {
        var contact = saturated(1, ScanTier.DEEP);
        var fields = new ArrayList<>(contact.fields());
        fields.removeIf(f -> f.field() == KnowledgeField.POWER_TOPOLOGY);
        fields.add(new DisclosedField(KnowledgeField.POWER_TOPOLOGY,
                new dev.voidcraft.model.sensor.PowerNetworkReading(3, 13, 1).encode()));
        var updated = new ContactProjection(contact.token(), ContactState.TRACKED, ScanTier.DEEP,
                new Confidence(1000), 0, Provenance.CREW_SHARED, TACTICAL, fields);
        var report = new ScienceProjection(new KnowledgeProjection(1, List.of(updated)), List.of(),
                Optional.of(new TargetSolutionProjection(contact.token(), ScanTier.DEEP, 1000, 50,
                        OptionalInt.empty(), Optional.empty(), false)), List.of(), InterferenceBand.SEVERE,
                Optional.empty());
        assertEquals(8, TacticalWirePage.authorizedLabels(report, contact.token(), 13));
        assertEquals(0, TacticalWirePage.authorizedLabels(report, contact.token(), 12));
        assertEquals(0, TacticalWirePage.authorizedLabels(report, new ContactToken(2), 13));
        var released = new ScienceProjection(report.knowledge(), List.of(), Optional.empty(),
                List.of(), InterferenceBand.SEVERE, Optional.empty());
        assertEquals(0, TacticalWirePage.authorizedLabels(released, contact.token(), 13));
    }

    private static int scienceBytes(KnowledgeBudget tier) {
        List<ContactProjection> contacts = new ArrayList<>();
        List<ScanProgressProjection> progress = new ArrayList<>();
        for (int index = 0; index < tier.maximumContacts(); index++) {
            ScanTier depth = index < tier.maximumDeepContacts() ? ScanTier.DEEP : ScanTier.BETTER;
            ContactProjection contact = saturated(index + 1L, depth);
            contacts.add(contact);
            progress.add(new ScanProgressProjection(contact.token(), depth, ScanTier.DEEP, 999, 4, 5));
        }
        List<LockProjection> locks = new ArrayList<>();
        for (int index = 0; index < LockProjection.MAXIMUM_PER_OBSERVER; index++) {
            locks.add(new LockProjection(new ContactToken(index + 1L), LockState.DEGRADED, LockCause.INTERFERENCE,
                    500, 1000, InterferenceBand.SEVERE));
        }
        ScienceProjection report = new ScienceProjection(new KnowledgeProjection(Long.MAX_VALUE, contacts), progress,
                Optional.of(new TargetSolutionProjection(new ContactToken(1L), ScanTier.DEEP, 1000, Integer.MAX_VALUE,
                        OptionalInt.of(Integer.MAX_VALUE), Optional.of(SubsystemClass.SHIELD_EMITTER), true)),
                locks, InterferenceBand.SEVERE, Optional.of(new PointDefenseProjection(255, 255, 255)));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ScienceReportPacket.write(buf, report);
        int length = buf.readableBytes();
        org.junit.jupiter.api.Assertions.assertEquals(report, ScienceReportPacket.read(buf));
        return length;
    }

    /** Every field a Tactical role may be disclosed at this depth, to its entry cap, at its widest. */
    private static ContactProjection saturated(long token, ScanTier tier) {
        List<DisclosedField> fields = new ArrayList<>();
        for (KnowledgeField field : KnowledgeField.values()) {
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
            if (!row.disclosedTo(tier, TACTICAL)) {
                continue;
            }
            DisclosurePrecision precision = row.precisionAt(tier);
            for (int entry = 0; entry < row.maximumEntries(); entry++) {
                fields.add(new DisclosedField(field, widest(row, precision, entry)));
            }
        }
        return new ContactProjection(new ContactToken(token), ContactState.TRACKED, tier, new Confidence(1000),
                Integer.MAX_VALUE, Provenance.CREW_SHARED, TACTICAL, fields);
    }

    private static DisclosedValue widest(FieldDisclosure row, DisclosurePrecision precision, int entry) {
        return switch (precision) {
            case EXISTENCE -> DisclosedValue.Existence.PRESENT;
            case COARSE -> new DisclosedValue.Bucket(row.coarseScale() - 1, row.coarseScale());
            case BANDED -> row.bandedScale() > 0
                    ? new DisclosedValue.Bucket(row.bandedScale() - 1, row.bandedScale())
                    : vector(row.vectorQuantum(), entry);
            case EXACT -> row.vectorQuantum() >= 1
                    ? vector(1, entry)
                    : new DisclosedValue.Exact(Long.MAX_VALUE - entry);
            case ABSENT -> throw new IllegalStateException("an absent field is never disclosed");
        };
    }

    private static DisclosedValue.Vector vector(int quantum, int entry) {
        long far = (Long.MAX_VALUE / quantum - entry) * quantum;
        return new DisclosedValue.Vector(far, -far, far, quantum);
    }

    // ------------------------------------------------------------------------ bridge readout

    /**
     * The widest bridge readout, either as the contract allows any seat ({@code contractWidest}: every
     * alert a hazard at the widest cause key, every crew role at the role cap) or as a Tactical seat
     * can actually be sent one (one shield alert per region, the standard role identifiers).
     */
    private static int bridgeReadoutBytes(boolean contractWidest) {
        List<BridgeAlert> alerts = new ArrayList<>();
        if (contractWidest) {
            String causeKey = "voidcraft:hazard." + "f".repeat(BridgeReadoutPacket.MAX_CAUSE_KEY_CHARS - 17);
            for (int index = 0; index < BridgeReadoutProjection.MAX_ALERTS; index++) {
                alerts.add(new BridgeAlert(AlertLevel.CRITICAL, AlertSource.HAZARD, Optional.empty(),
                        Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.of(new BlockCell(index, -index, index * 7)), causeKey));
            }
        } else {
            for (ShieldRegion region : ShieldRegion.values()) {
                alerts.add(new BridgeAlert(AlertLevel.CRITICAL, AlertSource.SHIELDS, Optional.empty(),
                        Optional.empty(), Optional.of(region), "voidcraft:shields.overcharge_stress"));
            }
        }
        StationRole role = contractWidest ? WIDEST_ROLE : new StationRole("voidcraft", "damage_control");
        List<StationSessionProjection> crew = new ArrayList<>();
        for (int index = 0; index < BridgeReadoutProjection.MAX_CREW; index++) {
            crew.add(new StationSessionProjection(true, Optional.of(role), Optional.of(SessionState.OPEN),
                    Optional.of(StationAccessMode.PHYSICAL), true, Optional.of(WIDEST_NAME)));
        }
        List<TacticalStationProjection.ShieldRegionRow> regions = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.add(new TacticalStationProjection.ShieldRegionRow(region, 1_000_000, true, true, 1_000_000,
                    Integer.MAX_VALUE, 1000, PowerFeed.SHORT, 950));
        }
        BridgeReadoutProjection readout = new BridgeReadoutProjection(true, Long.MAX_VALUE,
                new BridgeAlertProjection(true, AlertLevel.CRITICAL, alerts), HelmStationProjection.omitted(),
                EngineeringStationProjection.omitted(), crew, Integer.MAX_VALUE,
                new ControlLeaseProjection(true, Optional.of(role), Optional.of(ControlSharing.SHARED), true,
                        Optional.of(WIDEST_NAME), Optional.of(Long.MAX_VALUE)),
                TacticalStationProjection.of(regions, ShieldColour.BLUE), ScienceStationProjection.omitted(),
                DamageControlStationProjection.omitted());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        BridgeReadoutPacket.write(buf, BridgeReadoutPacket.Payload.readout(Long.MAX_VALUE, readout));
        return buf.readableBytes();
    }

    // ----------------------------------------------------------------------------- readiness

    private static int readinessBytes() {
        List<WeaponMountReadiness> weapons = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_WEAPONS; slot++) {
            weapons.add(new WeaponMountReadiness(slot, WeaponKind.SPINAL, Optional.of(WeaponFaultCode.OVERHEATED),
                    1000, 1000, PowerFeed.SHORT, ThermalAlarmLevel.DAMAGING, 2000, 3600, ComponentGrade.CAPITAL,
                    BankSector.VENTRAL, true));
        }
        List<LauncherReadiness> launchers = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_LAUNCHERS; slot++) {
            launchers.add(new LauncherReadiness(slot, MunitionKind.TORPEDO, Optional.of(LauncherFaultCode.ON_COOLDOWN),
                    PowerFeed.SHORT, ThermalAlarmLevel.DAMAGING, 2000, 3600,
                    Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 255, 255, 3600, true)),
                    ComponentGrade.CAPITAL, BankSector.VENTRAL, true));
        }
        List<PointDefenseMountReadiness> pointDefense = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_POINT_DEFENSE; slot++) {
            pointDefense.add(new PointDefenseMountReadiness(slot, PointDefenseMode.MANUAL, true, true,
                    PowerFeed.SHORT, ThermalAlarmLevel.DAMAGING, 2000, ComponentGrade.CAPITAL));
        }
        List<BankReadiness> banks = new ArrayList<>();
        for (WeaponBank bank : WeaponBank.all()) {
            banks.add(new BankReadiness(bank, 255, 254, 255, 254, ComponentGrade.CAPITAL, BankHold.OVERHEATED, 2000,
                    BankReadiness.MAXIMUM_SECONDS, bank.family() == BankFamily.LAUNCHER ? 255 : 0));
        }
        // Version 4 (Issue #289, ADR-0081; the rows are version 3's, Issue #276, with a sixth byte that is always
        // written): both tractor rows hold a hull the seat names by its own token, the widest a row rides, and
        // the hull has the most emitters beyond them a byte can count, every one holding.
        List<TractorEmitterReadiness> tractors = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_TACTICAL_TRACTORS; slot++) {
            tractors.add(new TractorEmitterReadiness(slot, ComponentGrade.CAPITAL, true, true,
                    Optional.of(TractorMode.PUSH), 1000, PowerFeed.SHORT, ThermalAlarmLevel.DAMAGING,
                    FireTargetRelation.OTHER_CONTACT, Optional.of(new ContactToken(Long.MAX_VALUE)),
                    TractorEmitterReadiness.MAXIMUM_METRES, 1000, Optional.of(TractorFaultCode.OVERSTRAINED)));
        }
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                weapons, TacticalReadinessProjection.MAXIMUM_OMITTED,
                launchers, TacticalReadinessProjection.MAXIMUM_OMITTED,
                pointDefense, TacticalReadinessProjection.MAXIMUM_OMITTED, true, banks, tractors,
                TacticalReadinessProjection.MAXIMUM_OMITTED_TRACTORS,
                TacticalReadinessProjection.MAXIMUM_OMITTED_TRACTORS);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        TacticalReadinessPacket.write(buf, TacticalReadinessPacket.Payload.report(Long.MAX_VALUE, report));
        return buf.readableBytes();
    }
}
