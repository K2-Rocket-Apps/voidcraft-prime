package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.lock.LockIndicatorPresentation;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.client.tactical.TacticalSection.Cell;
import dev.voidcraft.client.tactical.TacticalSection.Line;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Pure derivation behind the Tactical console: every section Issue #162 names, decided from the
 * three per-observer projections a Tactical seat receives, with nothing touching rendering.
 *
 * <p><b>Every value traces to one named projection field</b>, and the only three inputs are the
 * seat's own {@code voidcraft:science_report} ({@link ScienceProjection}), its own
 * {@code voidcraft:bridge_readout} ({@link BridgeReadoutProjection}), and its own
 * {@code voidcraft:tactical_readiness} ({@link TacticalReadinessProjection}). There is no fourth
 * source: a single-player integrated server holds the whole hidden truth in the same JVM, and
 * nothing here can reach it because nothing here is handed it.
 *
 * <p><b>Sensor-side derivation is not repeated.</b> Contact rows, the solution row, the
 * point-defense headline and the interference band come from {@link ScienceHudPresentation}; the
 * lock's state, reason and quality band come from {@link LockIndicatorPresentation}, via the same
 * tracker readouts the lock indicator draws. Whether a target field is unknown because the scan is
 * too shallow or because the role is not entitled to it is asked of {@link DisclosureMatrix} — the
 * same table the server's projection validates against — rather than restated here.
 *
 * <p><b>Unearned knowledge is {@code UNKNOWN}</b>, never a blank and never a zero: every reading is
 * a {@link TacticalReading}, and a field the report does not carry becomes
 * {@link TacticalReading.Unknown} with the reason the matrix gives.
 */
public final class TacticalConsolePresentation {

    /** Five uncertainty bands get a word each; any other scale is shown as a band number. */
    private static final int WORDED_UNCERTAINTY_BANDS = 5;

    /** A contact's plotted values are called stale below this confidence. */
    static final int STALE_CONFIDENCE_PERMILLE = 400;

    /** An own shield region reads as a warning below this charge, and critical below the next. */
    static final int SHIELD_WARNING_PERMILLE = 500;

    /** An own shield region reads as critical below this charge. */
    static final int SHIELD_CRITICAL_PERMILLE = 250;

    private static final int TICKS_PER_SECOND = 20;

    private TacticalConsolePresentation() {
    }

    /**
     * Everything the console shows.
     *
     * @param science the seat's own Science report, empty when none has arrived
     * @param locks the seat's locks as the shared lock tracker decided them, in the server's order
     * @param readout the seat's own bridge readout for the ship it stands on, empty when none
     * @param readiness the seat's own armament report for that ship, empty when none
     * @return the view
     */
    public static TacticalConsoleView viewOf(
            Optional<ScienceProjection> science,
            List<Readout> locks,
            Optional<BridgeReadoutProjection> readout,
            Optional<TacticalReadinessProjection> readiness) {
        Objects.requireNonNull(science, "science");
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(readout, "readout");
        Objects.requireNonNull(readiness, "readiness");
        Optional<TargetSolutionProjection> solution = science.flatMap(ScienceProjection::solution);
        Optional<ContactToken> target = solution.map(TargetSolutionProjection::contact);
        Optional<ContactProjection> contact = science.flatMap(report -> target.flatMap(token ->
                report.knowledge().contacts().stream().filter(c -> c.token().equals(token)).findFirst()));
        Optional<Readout> targetLock = target.flatMap(token ->
                locks.stream().filter(lock -> lock.contact().equals(token)).findFirst());
        List<TacticalSection> sections = List.of(
                targetSection(science, solution, contact),
                lockSection(science, target, targetLock, locks),
                targetShieldSection(science, target, contact),
                weaponsSection(readiness),
                ordnanceSection(readiness),
                pointDefenseSection(science, readiness),
                ownShieldSection(readout),
                ewarSection(science, locks),
                alertSection(readout));
        return new TacticalConsoleView(sections, target, targetLock);
    }

    // ------------------------------------------------------------------------------------ target

    static TacticalSection targetSection(
            Optional<ScienceProjection> science,
            Optional<TargetSolutionProjection> solution,
            Optional<ContactProjection> contact) {
        if (science.isEmpty()) {
            return single(TacticalSection.Id.TARGET, "voidcraft.tactical.target.contact",
                    TacticalReading.unknown(UnknownReason.NO_REPORT));
        }
        if (solution.isEmpty()) {
            int held = ScienceHudPresentation.rowsOf(science.get()).size();
            return new TacticalSection(TacticalSection.Id.TARGET, List.of(
                    Line.of(Cell.of("voidcraft.tactical.target.contact", TacticalReading.known(
                            ConsoleText.of("voidcraft.tactical.target.none"), ConsoleState.DISABLED))),
                    Line.of(Cell.of("voidcraft.tactical.target.held", TacticalReading.known(
                            ConsoleText.of("voidcraft.tactical.count", held), ConsoleState.NORMAL)))), 0);
        }
        TargetSolutionProjection designated = solution.get();
        // The same numbered label every tag, the plot, the lock rows and the viewscreens show for it.
        Cell id = Cell.of("voidcraft.tactical.target.contact", TacticalReading.known(
                ConsoleText.of(OverlayKeys.TAG_LABEL_SELECTED, designated.contact().value()),
                ConsoleState.SELECTED));
        if (contact.isEmpty()) {
            // Designated, but the contact is no longer in the seat's disclosed set: every fact about
            // it is gone with it, and the console says so rather than keeping the last values.
            TacticalReading gone = TacticalReading.unknown(UnknownReason.NO_DATA);
            return new TacticalSection(TacticalSection.Id.TARGET, List.of(
                    Line.of(id, Cell.of("voidcraft.tactical.target.scan", gone)),
                    Line.of(solutionCell(designated)),
                    Line.of(Cell.of("voidcraft.tactical.target.range", gone),
                            Cell.of("voidcraft.tactical.target.bearing", gone))), 0);
        }
        ContactProjection known = contact.get();
        Optional<ScienceHudPresentation.ContactRow> row = ScienceHudPresentation.rowsOf(science.get()).stream()
                .filter(candidate -> candidate.token().equals(known.token()))
                .findFirst();
        // Six short lines, most decisive first: what it is and how deep, whether guidance can use
        // it, where it is, what it is, how fresh, and how wide the plot. Each fits one row of the
        // console's column, so none is ever pushed below the fold by its neighbour wrapping.
        return new TacticalSection(TacticalSection.Id.TARGET, List.of(
                Line.of(id, Cell.of("voidcraft.tactical.target.scan", scanReading(known, row))),
                Line.of(solutionCell(designated)),
                Line.of(Cell.of("voidcraft.tactical.target.range", bandReading(known, KnowledgeField.RANGE_BAND)),
                        Cell.of("voidcraft.tactical.target.bearing", bearingReading(known))),
                Line.of(Cell.of("voidcraft.tactical.target.size", bandReading(known, KnowledgeField.SIZE_BAND)),
                        Cell.of("voidcraft.tactical.target.iff", relationReading(known))),
                Line.of(Cell.of("voidcraft.tactical.target.motion", motionReading(known)),
                        Cell.of("voidcraft.tactical.target.confidence", confidenceReading(known))),
                Line.of(Cell.of("voidcraft.tactical.target.uncertainty", uncertaintyReading(row)))), 0);
    }

    private static Cell solutionCell(TargetSolutionProjection solution) {
        ConsoleText aim = solution.subsystemClass()
                .map(subsystem -> ConsoleText.of(keyOf("voidcraft.tactical.subsystem", subsystem.name())))
                .orElse(ConsoleText.of("voidcraft.tactical.target.whole_hull"));
        ConsoleState state = solution.staleSubsystem() ? ConsoleState.STALE : ConsoleState.NORMAL;
        String key = solution.staleSubsystem()
                ? "voidcraft.tactical.target.solution_stale_value"
                : "voidcraft.tactical.target.solution_value";
        return Cell.of("voidcraft.tactical.target.solution", TacticalReading.known(
                ConsoleText.of(key, solution.qualityPermille() / 10, aim), state));
    }

    private static TacticalReading scanReading(
            ContactProjection contact, Optional<ScienceHudPresentation.ContactRow> row) {
        if (row.isEmpty()) {
            // No progress entry for a disclosed contact means the report is inconsistent; the
            // console does not guess whether a deeper tier is reachable.
            return TacticalReading.unknown(UnknownReason.NO_DATA);
        }
        ConsoleText tier = ConsoleText.of(keyOf("voidcraft.tactical.tier", contact.tier().name()));
        if (row.get().tier().compareTo(row.get().deepestReachable()) >= 0) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.target.scan_max", tier),
                    ConsoleState.NORMAL);
        }
        return TacticalReading.known(
                ConsoleText.of("voidcraft.tactical.target.scan_progress", tier, row.get().progressPermille() / 10),
                ConsoleState.NORMAL);
    }

    private static TacticalReading confidenceReading(ContactProjection contact) {
        ConsoleState state = contact.confidence().permille() < STALE_CONFIDENCE_PERMILLE
                ? ConsoleState.STALE
                : ConsoleState.NORMAL;
        return TacticalReading.known(ConsoleText.of("voidcraft.tactical.target.confidence_value",
                contact.confidence().permille() / 10, seconds(contact.ageTicks())), state);
    }

    private static TacticalReading uncertaintyReading(Optional<ScienceHudPresentation.ContactRow> row) {
        if (row.isEmpty()) {
            return TacticalReading.unknown(UnknownReason.NO_DATA);
        }
        int band = row.get().uncertaintyBand();
        int count = row.get().uncertaintyBandCount();
        ConsoleText text = count == WORDED_UNCERTAINTY_BANDS
                ? ConsoleText.of(keyOf("voidcraft.tactical.uncertainty", Integer.toString(band)))
                : ConsoleText.of("voidcraft.tactical.band", band + 1, count);
        return TacticalReading.known(text, ConsoleState.NORMAL);
    }

    private static TacticalReading bandReading(ContactProjection contact, KnowledgeField field) {
        return fieldReading(contact, field, value -> value instanceof DisclosedValue.Bucket bucket
                ? Optional.of(ConsoleText.of("voidcraft.tactical.band", bucket.index() + 1, bucket.bucketCount()))
                : Optional.empty());
    }

    /**
     * The disclosed relation in words (ADR-0052's bucket meaning), never as a bare {@code n/4}; UNKNOWN
     * with its reason when it was not disclosed.
     */
    private static TacticalReading relationReading(ContactProjection contact) {
        return fieldReading(contact, KnowledgeField.IFF_RELATION, value -> value instanceof DisclosedValue.Bucket bucket
                ? IffRelation.of(bucket).map(relation -> ConsoleText.of(OverlayKeys.relationKey(relation)))
                : Optional.empty());
    }

    private static TacticalReading bearingReading(ContactProjection contact) {
        return fieldReading(contact, KnowledgeField.BEARING, value -> {
            if (!(value instanceof DisclosedValue.Bucket bucket)) {
                return Optional.empty();
            }
            // A bearing bucket is a sector of the full circle, so its edges are exactly what was
            // disclosed and nothing finer: bucket i of n spans [i, i + 1) * 360 / n degrees.
            long from = Math.round(bucket.index() * 360.0 / bucket.bucketCount());
            long to = Math.round((bucket.index() + 1) * 360.0 / bucket.bucketCount());
            return Optional.of(ConsoleText.of("voidcraft.tactical.target.bearing_sector", from, to));
        });
    }

    private static TacticalReading motionReading(ContactProjection contact) {
        return fieldReading(contact, KnowledgeField.MOTION_STATE, value -> value instanceof DisclosedValue.Bucket bucket
                ? Optional.of(ConsoleText.of(bucket.index() == 0
                        ? "voidcraft.tactical.target.motion.holding"
                        : "voidcraft.tactical.target.motion.under_way"))
                : Optional.empty());
    }

    /**
     * One disclosed field as a reading: its value when the report carries it, otherwise
     * {@code UNKNOWN} with the reason {@link DisclosureMatrix} gives for this seat's tier and grants.
     *
     * <p>The role gate is asked first because it is the more useful answer: a field this role can
     * never see is not fixed by scanning deeper, and telling the operator to scan would send them
     * after something the table will not give them at any depth.
     */
    static TacticalReading fieldReading(
            ContactProjection contact,
            KnowledgeField field,
            Function<DisclosedValue, Optional<ConsoleText>> render) {
        List<DisclosedField> entries = contact.entriesOf(field);
        if (!entries.isEmpty()) {
            Optional<ConsoleText> text = render.apply(entries.get(0).value());
            if (text.isPresent()) {
                return TacticalReading.known(text.get(), ConsoleState.NORMAL);
            }
            return TacticalReading.unknown(UnknownReason.NO_DATA);
        }
        return TacticalReading.unknown(reasonAbsent(contact, field));
    }

    static UnknownReason reasonAbsent(ContactProjection contact, KnowledgeField field) {
        FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
        if (!row.admits(contact.grants())) {
            return UnknownReason.NOT_ENTITLED;
        }
        if (row.precisionAt(contact.tier()) == DisclosurePrecision.ABSENT) {
            return UnknownReason.NEEDS_SCAN;
        }
        return UnknownReason.NO_DATA;
    }

    // -------------------------------------------------------------------------------------- lock

    static TacticalSection lockSection(
            Optional<ScienceProjection> science,
            Optional<ContactToken> target,
            Optional<Readout> targetLock,
            List<Readout> locks) {
        if (science.isEmpty()) {
            return single(TacticalSection.Id.LOCK, "voidcraft.tactical.lock.state",
                    TacticalReading.unknown(UnknownReason.NO_REPORT));
        }
        List<Line> lines = new ArrayList<>();
        if (target.isEmpty()) {
            // NO TARGET, in words, with what to do about it: the number of contacts this seat could
            // designate with Next target, or that it holds none.
            int held = science.get().knowledge().contacts().size();
            lines.add(Line.of(Cell.of("voidcraft.tactical.lock.state", TacticalReading.known(
                    held == 0 ? ConsoleText.of(TargetStatus.Keys.NO_TARGET_EMPTY)
                            : ConsoleText.of(TargetStatus.Keys.NO_TARGET_HELD, held),
                    ConsoleState.DISABLED))));
        } else {
            // Which contact the lock below is on: the designated one, by the same number every other
            // surface uses, so an operator always knows what the lock is on.
            lines.add(Line.of(Cell.of("voidcraft.tactical.lock.on", TacticalReading.known(
                    ConsoleText.of(OverlayKeys.TAG_LABEL_SELECTED, target.get().value()), ConsoleState.SELECTED))));
        }
        if (target.isPresent() && targetLock.isEmpty()) {
            lines.add(Line.of(Cell.of("voidcraft.tactical.lock.state", TacticalReading.known(
                    ConsoleText.of("voidcraft.lock.state.unlocked"), ConsoleState.DISABLED))));
        } else if (target.isPresent()) {
            Readout lock = targetLock.get();
            List<Cell> cells = new ArrayList<>();
            cells.add(Cell.of("voidcraft.tactical.lock.state",
                    TacticalReading.known(ConsoleText.of(lock.stateKey()), stateOf(lock.tone()))));
            if (lock.progressVisible()) {
                cells.add(Cell.of("voidcraft.tactical.lock.progress", TacticalReading.known(
                        ConsoleText.of("voidcraft.console.permille_percent", lock.progressPermille() / 10),
                        ConsoleState.NORMAL)));
            }
            if (lock.qualityVisible()) {
                cells.add(Cell.of("voidcraft.tactical.lock.quality", TacticalReading.known(
                        ConsoleText.of(LockIndicatorPresentation.QUALITY_LABEL_KEY, lock.qualityPercent(),
                                ConsoleText.of(lock.qualityKey())),
                        stateOf(lock.tone()))));
            }
            lines.add(new Line(cells));
            if (lock.causeVisible()) {
                lines.add(Line.of(Cell.of("voidcraft.tactical.lock.cause",
                        TacticalReading.known(ConsoleText.of(lock.causeKey()), stateOf(lock.tone())))));
            }
        }
        long others = locks.stream()
                .filter(TacticalConsolePresentation::live)
                .filter(lock -> targetLock.map(held -> !held.contact().equals(lock.contact())).orElse(true))
                .count();
        if (others > 0) {
            lines.add(Line.of(Cell.of("voidcraft.tactical.lock.others", TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.count", others), ConsoleState.NORMAL))));
        }
        return new TacticalSection(TacticalSection.Id.LOCK, lines, 0);
    }

    // ---------------------------------------------------------------------------- target shields

    static TacticalSection targetShieldSection(
            Optional<ScienceProjection> science, Optional<ContactToken> target, Optional<ContactProjection> contact) {
        if (science.isEmpty()) {
            return single(TacticalSection.Id.TARGET_SHIELDS, "voidcraft.tactical.target_shields.presence",
                    TacticalReading.unknown(UnknownReason.NO_REPORT));
        }
        if (target.isEmpty()) {
            return single(TacticalSection.Id.TARGET_SHIELDS, "voidcraft.tactical.target_shields.presence",
                    TacticalReading.known(ConsoleText.of("voidcraft.tactical.target.none"), ConsoleState.DISABLED));
        }
        if (contact.isEmpty()) {
            TacticalReading gone = TacticalReading.unknown(UnknownReason.NO_DATA);
            return new TacticalSection(TacticalSection.Id.TARGET_SHIELDS, List.of(
                    Line.of(Cell.of("voidcraft.tactical.target_shields.presence", gone),
                            Cell.of("voidcraft.tactical.target_shields.strength", gone))), 0);
        }
        ContactProjection known = contact.get();
        return new TacticalSection(TacticalSection.Id.TARGET_SHIELDS, List.of(
                Line.of(Cell.of("voidcraft.tactical.target_shields.presence", presenceReading(known))),
                Line.of(Cell.of("voidcraft.tactical.target_shields.strength",
                        bandReading(known, KnowledgeField.SHIELD_STRENGTH_BAND))),
                Line.of(Cell.of("voidcraft.tactical.target_shields.regions", regionChargeReading(known))),
                Line.of(Cell.of("voidcraft.tactical.target_shields.frequency", frequencyReading(known)))), 0);
    }

    /**
     * Whether the target has shields raised.
     *
     * <p>{@code SHIELD_PRESENCE} is an existence field: at a depth that discloses it, the reduction
     * emits it when the target has shields and emits nothing when it has none. So — and only at such
     * a depth — its absence is itself the answer, that none were detected, rather than an unknown.
     */
    private static TacticalReading presenceReading(ContactProjection contact) {
        if (contact.carries(KnowledgeField.SHIELD_PRESENCE)) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.target_shields.raised"),
                    ConsoleState.WARNING);
        }
        UnknownReason reason = reasonAbsent(contact, KnowledgeField.SHIELD_PRESENCE);
        if (reason == UnknownReason.NO_DATA) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.target_shields.none_detected"),
                    ConsoleState.NORMAL);
        }
        return TacticalReading.unknown(reason);
    }

    private static TacticalReading regionChargeReading(ContactProjection contact) {
        List<DisclosedField> entries = contact.entriesOf(KnowledgeField.SHIELD_REGION_CHARGE);
        if (entries.isEmpty()) {
            return TacticalReading.unknown(reasonAbsent(contact, KnowledgeField.SHIELD_REGION_CHARGE));
        }
        long weakest = Long.MAX_VALUE;
        for (DisclosedField entry : entries) {
            if (entry.value() instanceof DisclosedValue.Exact exact) {
                long charge = dev.voidcraft.model.sensor.ShieldFaceReading.charge(exact.value());
                weakest = Math.min(weakest, charge);
            }
        }
        if (weakest == Long.MAX_VALUE) {
            return TacticalReading.unknown(UnknownReason.NO_DATA);
        }
        return TacticalReading.known(
                ConsoleText.of("voidcraft.tactical.target_shields.weakest", weakest / 10, entries.size()),
                ConsoleState.NORMAL);
    }

    private static TacticalReading frequencyReading(ContactProjection contact) {
        return fieldReading(contact, KnowledgeField.SHIELD_FREQUENCY_EXACT, value ->
                value instanceof DisclosedValue.Exact exact
                        ? Optional.of(ConsoleText.of("voidcraft.tactical.frequency_value", exact.value() / 10.0))
                        : Optional.empty());
    }

    // ----------------------------------------------------------------------------------- weapons

    static TacticalSection weaponsSection(Optional<TacticalReadinessProjection> readiness) {
        if (readiness.isEmpty()) {
            return single(TacticalSection.Id.WEAPONS, "voidcraft.tactical.weapons.mounts",
                    TacticalReading.unknown(UnknownReason.NO_REPORT));
        }
        TacticalReadinessProjection report = readiness.get();
        if (report.weapons().isEmpty()) {
            return single(TacticalSection.Id.WEAPONS, "voidcraft.tactical.weapons.mounts", TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.weapons.none"), ConsoleState.DISABLED));
        }
        List<Line> lines = new ArrayList<>();
        for (WeaponMountReadiness mount : report.weapons()) {
            ConsoleText label = ConsoleText.of("voidcraft.tactical.weapons.mount", mount.slot(), kindText(mount));
            // One table row per mount: status, then the capacitor with the feed that fills it (power
            // availability is one reading, not two), then heat.
            TacticalReading feed = powerReading(mount.power());
            lines.add(Line.of(
                    new Cell(label, weaponStatus(mount)),
                    Cell.of("voidcraft.tactical.weapons.capacitor", TacticalReading.known(
                            ConsoleText.of("voidcraft.tactical.weapons.capacitor_value",
                                    mount.capacitorPermille() / 10, feed.text()),
                            feed.state())),
                    Cell.of("voidcraft.tactical.heat", heatReading(mount.alarm(), mount.heatPermille()))));
        }
        return new TacticalSection(TacticalSection.Id.WEAPONS, lines, report.omittedWeapons());
    }

    /**
     * A mount's kind as its row names it. A flak cannon's row also names its class (Issue #716), since a Light, a
     * Standard and a Capital cannon differ in reach, cadence and Barrage, and the gunner chooses between them.
     *
     * @param mount the mount
     * @return its kind, with the class for a flak cannon
     */
    static ConsoleText kindText(WeaponMountReadiness mount) {
        ConsoleText kind = ConsoleText.of(keyOf("voidcraft.tactical.weapon_kind", mount.kind().name()));
        if (mount.kind() != dev.voidcraft.model.weapon.WeaponKind.FLAK) {
            return kind;
        }
        // Issue #716: a flak cannon is named with its class, the same glyph the banks key shows.
        return ConsoleText.of("voidcraft.tactical.weapon_kind.flak_class",
                TacticalBanksPresentation.glyph(mount.grade()));
    }

    static TacticalReading weaponStatus(WeaponMountReadiness mount) {
        if (mount.blocking().isEmpty()) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.status.ready"),
                    mount.alarm() == ThermalAlarmLevel.NOMINAL ? ConsoleState.NORMAL : ConsoleState.WARNING);
        }
        WeaponFaultCode code = mount.blocking().get();
        return switch (code) {
            case ON_COOLDOWN -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.cycling", mount.cooldownSeconds()), ConsoleState.STALE);
            case INSUFFICIENT_CHARGE -> mount.power() == PowerFeed.UNFED
                    ? TacticalReading.known(
                            ConsoleText.of("voidcraft.tactical.status.unpowered"), ConsoleState.CRITICAL)
                    : TacticalReading.known(ConsoleText.of("voidcraft.tactical.status.charging"),
                            mount.power() == PowerFeed.SHORT ? ConsoleState.WARNING : ConsoleState.STALE);
            case OVERHEATED -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.overheated"), ConsoleState.CRITICAL);
            case INOPERATIVE, WEAPON_UNKNOWN, OUT_OF_ARC, OWN_HULL_IN_LINE -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.offline"), ConsoleState.CRITICAL);
            // ADR-0148: held by the ship's own stealth field.
            case CLOAKED -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.cloaked"), ConsoleState.WARNING);
            case STEALTH_RECOVERY -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.stealth_recovery"), ConsoleState.STALE);
        };
    }

    // ---------------------------------------------------------------------------------- ordnance

    static TacticalSection ordnanceSection(Optional<TacticalReadinessProjection> readiness) {
        if (readiness.isEmpty()) {
            return single(TacticalSection.Id.ORDNANCE, "voidcraft.tactical.ordnance.launchers",
                    TacticalReading.unknown(UnknownReason.NO_REPORT));
        }
        TacticalReadinessProjection report = readiness.get();
        if (report.launchers().isEmpty()) {
            return single(TacticalSection.Id.ORDNANCE, "voidcraft.tactical.ordnance.launchers", TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.ordnance.none"), ConsoleState.DISABLED));
        }
        List<Line> lines = new ArrayList<>();
        for (LauncherReadiness launcher : report.launchers()) {
            ConsoleText label = ConsoleText.of("voidcraft.tactical.ordnance.launcher", launcher.slot(),
                    ConsoleText.of(keyOf("voidcraft.tactical.munition", launcher.chambered().name())));
            lines.add(Line.of(
                    new Cell(label, launcherStatus(launcher)),
                    Cell.of("voidcraft.tactical.ordnance.magazine", magazineReading(launcher.magazine())),
                    Cell.of("voidcraft.tactical.heat", heatReading(launcher.alarm(), launcher.heatPermille()))));
        }
        return new TacticalSection(TacticalSection.Id.ORDNANCE, lines, report.omittedLaunchers());
    }

    static TacticalReading launcherStatus(LauncherReadiness launcher) {
        if (launcher.blocking().isEmpty()) {
            // ARMED, not READY: the report's empty blocking reason is the tube's, and says nothing
            // about a target. Launch names the seat's designation (#235) and is refused as
            // NO_DESIGNATION without one, so the word says what is true of the tube, not the button.
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.status.armed"),
                    launcher.alarm() == ThermalAlarmLevel.NOMINAL ? ConsoleState.NORMAL : ConsoleState.WARNING);
        }
        LauncherFaultCode code = launcher.blocking().get();
        return switch (code) {
            case ON_COOLDOWN -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.cycling", launcher.cooldownSeconds()),
                    ConsoleState.STALE);
            case OVERHEATED -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.overheated"), ConsoleState.CRITICAL);
            // Issue #239: a tube not yet served its launch power. With no share it is coming off its
            // cycle and is served next tick; otherwise the network is failing it, as for a capacitor.
            case UNPOWERED -> launcher.power() == PowerFeed.UNFED
                    ? TacticalReading.known(
                            ConsoleText.of("voidcraft.tactical.status.unpowered"), ConsoleState.CRITICAL)
                    : TacticalReading.known(ConsoleText.of("voidcraft.tactical.status.charging"),
                            launcher.power() == PowerFeed.SHORT ? ConsoleState.WARNING : ConsoleState.STALE);
            case MAGAZINE_EMPTY -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.magazine_empty"), ConsoleState.WARNING);
            case LAUNCHER_UNKNOWN -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.no_magazine"), ConsoleState.CRITICAL);
            case INOPERATIVE -> TacticalReading.known(ConsoleText.of(
                    launcher.magazine().map(MagazineReadiness::operational).orElse(true)
                            ? "voidcraft.tactical.status.offline"
                            : "voidcraft.tactical.status.magazine_offline"), ConsoleState.CRITICAL);
            case OUT_OF_ARC, NO_TARGET_FOR_GUIDED_ROUND, MUNITION_UNSUPPORTED -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.offline"), ConsoleState.CRITICAL);
            case CLOAKED -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.cloaked"), ConsoleState.WARNING);
            case STEALTH_RECOVERY -> TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.status.stealth_recovery"), ConsoleState.STALE);
        };
    }

    private static TacticalReading magazineReading(Optional<MagazineReadiness> magazine) {
        if (magazine.isEmpty()) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.ordnance.unwired"), ConsoleState.CRITICAL);
        }
        MagazineReadiness held = magazine.get();
        ConsoleState state = held.rounds() == 0 ? ConsoleState.WARNING : ConsoleState.NORMAL;
        if (held.reloadSeconds() > 0) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.ordnance.rounds_reloading",
                    held.rounds(), held.capacity(), held.reloadSeconds()), state);
        }
        return TacticalReading.known(
                ConsoleText.of("voidcraft.tactical.ordnance.rounds", held.rounds(), held.capacity()), state);
    }

    // ----------------------------------------------------------------------------- point defense

    static TacticalSection pointDefenseSection(
            Optional<ScienceProjection> science, Optional<TacticalReadinessProjection> readiness) {
        Optional<ScienceHudPresentation.PointDefenseRow> array =
                science.flatMap(ScienceHudPresentation::pointDefenseRowOf);
        TacticalReading mode;
        if (array.isPresent()) {
            ScienceHudPresentation.PointDefenseRow row = array.get();
            mode = TacticalReading.known(ConsoleText.of("voidcraft.tactical.point_defense.mode_value",
                    ConsoleText.of(keyOf("voidcraft.pointdefense.headline", row.headline().name())),
                    row.auto(), row.manual(), row.off()),
                    row.headline() == ScienceHudPresentation.PointDefenseRow.Headline.AUTO
                            ? ConsoleState.NORMAL
                            : ConsoleState.WARNING);
        } else if (science.isEmpty()) {
            mode = TacticalReading.unknown(UnknownReason.NO_REPORT);
        } else {
            // The Science report carries the array only when the hull has an operational mount; a
            // report without one is that fact, not a gap.
            mode = TacticalReading.known(ConsoleText.of("voidcraft.tactical.point_defense.none_operational"),
                    ConsoleState.DISABLED);
        }
        TacticalReading engaging;
        TacticalReading condition;
        if (readiness.isEmpty()) {
            // One cell, not two: with no armament report the row has one thing to say.
            return new TacticalSection(TacticalSection.Id.POINT_DEFENSE, List.of(
                    Line.of(Cell.of("voidcraft.tactical.point_defense.mode", mode)),
                    Line.of(Cell.of("voidcraft.tactical.point_defense.engaging",
                            TacticalReading.unknown(UnknownReason.NO_REPORT)))), 0);
        } else {
            List<PointDefenseMountReadiness> mounts = readiness.get().pointDefense();
            long active = mounts.stream().filter(PointDefenseMountReadiness::engaging).count();
            long offline = mounts.stream().filter(mount -> !mount.operational()).count();
            long hot = mounts.stream().filter(mount -> mount.alarm() != ThermalAlarmLevel.NOMINAL).count();
            long starved = mounts.stream()
                    .filter(mount -> mount.power() == PowerFeed.SHORT || mount.power() == PowerFeed.UNFED).count();
            // An aggregate section: mounts beyond the report's ceiling are not rows to hide but mounts
            // this count cannot see, so the count says how many it covers rather than pretending.
            engaging = TacticalReading.known(readiness.get().omittedPointDefense() == 0
                            ? ConsoleText.of("voidcraft.tactical.of_count", active, mounts.size())
                            : ConsoleText.of("voidcraft.tactical.of_count_partial", active, mounts.size()),
                    active > 0 ? ConsoleState.WARNING : ConsoleState.NORMAL);
            if (offline > 0) {
                condition = TacticalReading.known(
                        ConsoleText.of("voidcraft.tactical.point_defense.offline", offline), ConsoleState.CRITICAL);
            } else if (starved > 0) {
                condition = TacticalReading.known(
                        ConsoleText.of("voidcraft.tactical.point_defense.starved", starved), ConsoleState.WARNING);
            } else if (hot > 0) {
                condition = TacticalReading.known(
                        ConsoleText.of("voidcraft.tactical.point_defense.hot", hot), ConsoleState.WARNING);
            } else {
                condition = TacticalReading.known(ConsoleText.of("voidcraft.tactical.point_defense.nominal"),
                        mounts.isEmpty() ? ConsoleState.DISABLED : ConsoleState.NORMAL);
            }
        }
        return new TacticalSection(TacticalSection.Id.POINT_DEFENSE, List.of(
                Line.of(Cell.of("voidcraft.tactical.point_defense.mode", mode)),
                Line.of(Cell.of("voidcraft.tactical.point_defense.engaging", engaging),
                        Cell.of("voidcraft.tactical.point_defense.condition", condition))), 0);
    }

    // ------------------------------------------------------------------------------- own shields

    static TacticalSection ownShieldSection(Optional<BridgeReadoutProjection> readout) {
        if (readout.isEmpty()) {
            return single(TacticalSection.Id.OWN_SHIELDS, "voidcraft.tactical.own_shields.regions",
                    TacticalReading.unknown(UnknownReason.NO_REPORT));
        }
        TacticalStationProjection tactical = readout.get().tactical();
        if (!tactical.present()) {
            return single(TacticalSection.Id.OWN_SHIELDS, "voidcraft.tactical.own_shields.regions",
                    TacticalReading.known(ConsoleText.of("voidcraft.tactical.own_shields.none"),
                            ConsoleState.DISABLED));
        }
        List<Line> lines = new ArrayList<>();
        for (TacticalStationProjection.ShieldRegionRow row : tactical.regions()) {
            ConsoleText label = ConsoleText.of(keyOf("voidcraft.tactical.region_short", row.region().name()));
            lines.add(Line.of(
                    new Cell(label, regionStatus(row)),
                    Cell.of("voidcraft.tactical.power", regionFeed(row)),
                    Cell.of("voidcraft.tactical.own_shields.overcharge", TacticalReading.known(
                            ConsoleText.of("voidcraft.console.permille_percent", row.overchargeTargetPermille() / 10),
                            row.overchargeTargetPermille() > 1000 ? ConsoleState.SELECTED : ConsoleState.NORMAL))));
        }
        return new TacticalSection(TacticalSection.Id.OWN_SHIELDS, lines, 0);
    }

    static TacticalReading regionStatus(TacticalStationProjection.ShieldRegionRow row) {
        if (row.collapsed()) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.region_state.down"), ConsoleState.CRITICAL);
        }
        if (!row.enabled()) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.region_state.off"), ConsoleState.DISABLED);
        }
        ConsoleState state;
        if (row.chargePermille() < SHIELD_CRITICAL_PERMILLE || row.feed() == PowerFeed.UNFED) {
            state = ConsoleState.CRITICAL;
        } else if (row.chargePermille() < SHIELD_WARNING_PERMILLE || row.feed() == PowerFeed.SHORT) {
            state = ConsoleState.WARNING;
        } else {
            state = ConsoleState.NORMAL;
        }
        return TacticalReading.known(
                ConsoleText.of("voidcraft.console.permille_percent", row.chargePermille() / 10), state);
    }

    private static TacticalReading regionFeed(TacticalStationProjection.ShieldRegionRow row) {
        if (row.feed() == PowerFeed.SHORT) {
            return TacticalReading.known(
                    ConsoleText.of("voidcraft.tactical.power.short_value", row.feedPermille() / 10),
                    ConsoleState.WARNING);
        }
        return powerReading(row.feed());
    }

    // -------------------------------------------------------------------------------------- ewar

    static TacticalSection ewarSection(Optional<ScienceProjection> science, List<Readout> locks) {
        if (science.isEmpty()) {
            return single(TacticalSection.Id.EWAR, "voidcraft.tactical.ewar.interference",
                    TacticalReading.unknown(UnknownReason.NO_REPORT));
        }
        InterferenceBand band = science.get().interference();
        ConsoleState bandState = switch (band) {
            case NONE -> ConsoleState.NORMAL;
            case LIGHT, MODERATE -> ConsoleState.WARNING;
            case SEVERE -> ConsoleState.CRITICAL;
        };
        List<Readout> live = locks.stream().filter(TacticalConsolePresentation::live).toList();
        long jammed = live.stream()
                .filter(lock -> lock.cause() == LockIndicatorPresentation.CauseKind.JAMMED)
                .count();
        return new TacticalSection(TacticalSection.Id.EWAR, List.of(Line.of(
                Cell.of("voidcraft.tactical.ewar.interference", TacticalReading.known(
                        ConsoleText.of(keyOf("voidcraft.ewar.band", band.name())), bandState)),
                Cell.of("voidcraft.tactical.ewar.jammed_locks", TacticalReading.known(
                        ConsoleText.of("voidcraft.tactical.of_count", jammed, live.size()),
                        jammed > 0 ? ConsoleState.WARNING : ConsoleState.NORMAL)))), 0);
    }

    // ------------------------------------------------------------------------------------ alerts

    static TacticalSection alertSection(Optional<BridgeReadoutProjection> readout) {
        if (readout.isEmpty()) {
            return single(TacticalSection.Id.ALERTS, "voidcraft.tactical.alerts.condition",
                    TacticalReading.unknown(UnknownReason.NO_REPORT));
        }
        BridgeAlertProjection alerts = readout.get().alerts();
        List<Line> lines = new ArrayList<>();
        lines.add(Line.of(Cell.of("voidcraft.tactical.alerts.condition", TacticalReading.known(
                ConsoleText.of(keyOf("voidcraft.alert", alerts.shipLevel().name())), stateOf(alerts.shipLevel())))));
        for (BridgeAlert alert : alerts.entries()) {
            ConsoleText where = alert.region()
                    .map(region -> ConsoleText.of(keyOf("voidcraft.shields.region", region.name())))
                    .orElse(ConsoleText.of(keyOf("voidcraft.tactical.alert_source", alert.source().name())));
            lines.add(Line.of(new Cell(where,
                    TacticalReading.known(ConsoleText.of(causeKeyOf(alert)), stateOf(alert.level())))));
        }
        return new TacticalSection(TacticalSection.Id.ALERTS, lines, 0);
    }

    /**
     * The lang key for one alert's cause.
     *
     * <p>{@code BridgeAlertSystem} names a cause as a namespaced identifier such as
     * {@code voidcraft:shields.collapse}; its translation lives under
     * {@code voidcraft.tactical.alert_cause.} followed by the identifier's path, so every cause the
     * alert system can build for a source Tactical receives has its own string rather than showing a
     * raw identifier.
     */
    static String causeKeyOf(BridgeAlert alert) {
        String causeKey = alert.causeKey();
        int separator = causeKey.indexOf(':');
        String path = separator < 0 ? causeKey : causeKey.substring(separator + 1);
        return keyOf("voidcraft.tactical.alert_cause", path);
    }

    // ----------------------------------------------------------------------------------- helpers

    private static TacticalReading heatReading(ThermalAlarmLevel alarm, int heatPermille) {
        ConsoleState state = switch (alarm) {
            case NOMINAL -> ConsoleState.NORMAL;
            case WARNING -> ConsoleState.WARNING;
            case CRITICAL, DAMAGING -> ConsoleState.CRITICAL;
        };
        return TacticalReading.known(ConsoleText.of("voidcraft.console.permille_percent", heatPermille / 10), state);
    }

    static TacticalReading powerReading(PowerFeed feed) {
        ConsoleState state = switch (feed) {
            case IDLE, FED -> ConsoleState.NORMAL;
            case SHORT -> ConsoleState.WARNING;
            case UNFED -> ConsoleState.CRITICAL;
        };
        return TacticalReading.known(ConsoleText.of(keyOf("voidcraft.tactical.power", feed.name())), state);
    }

    private static ConsoleState stateOf(LockIndicatorPresentation.Tone tone) {
        return switch (tone) {
            case IDLE -> ConsoleState.DISABLED;
            case PROGRESS -> ConsoleState.SELECTED;
            case GOOD -> ConsoleState.LOCKED;
            case WARNING -> ConsoleState.WARNING;
            case CRITICAL -> ConsoleState.CRITICAL;
        };
    }

    static ConsoleState stateOf(AlertLevel level) {
        return switch (level) {
            case NOMINAL -> ConsoleState.NORMAL;
            case CAUTION, WARNING -> ConsoleState.WARNING;
            case CRITICAL -> ConsoleState.CRITICAL;
        };
    }

    /**
     * Whether a lock is still one the seat holds: anything but released. A broken lock the server is
     * retaining for reacquisition still counts; one that has ended does not.
     */
    static boolean live(Readout lock) {
        return lock.state() != dev.voidcraft.model.lock.LockState.RELEASED;
    }

    private static TacticalSection single(TacticalSection.Id id, String labelKey, TacticalReading value) {
        return new TacticalSection(id, List.of(Line.of(Cell.of(labelKey, value))), 0);
    }

    private static int seconds(int ticks) {
        return (ticks + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND;
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }
}
