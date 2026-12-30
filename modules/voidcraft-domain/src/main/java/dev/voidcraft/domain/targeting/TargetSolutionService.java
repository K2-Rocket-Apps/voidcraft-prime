package dev.voidcraft.domain.targeting;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SubsystemIdentity;
import dev.voidcraft.domain.sensor.SurveyDetail;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Turns one observer's designation into the solution a weapon may act on.
 *
 * <p>This is where "target references require knowledge entitlement and stable versioned component
 * identity" is enforced, and both halves are enforced against something already true rather than
 * against a second copy of the rules.
 *
 * <p>Entitlement is checked against the observer's own contact record, not against their role
 * directly. A subsystem is selectable only if the observer actually holds a disclosed cell that
 * matches it, under a field their grants allow. That makes the check a consequence of ADR-0031's
 * disclosure matrix rather than a restatement of it: Tactical holds {@code WEAPON_MOUNT_CELLS} and
 * {@code STRUCTURAL_WEAKNESS}, so Tactical can aim at a mount or a weak point; Science holds
 * {@code SUBSYSTEM_CELLS}, so Science can name any component the analysis resolved. Neither table
 * is written twice, so neither can drift.
 *
 * <p>Identity is versioned against the live registry. A component that has changed since the scan
 * still produces a solution, marked stale and paying for it in quality; a component that has gone
 * produces a refusal rather than a solution aimed at empty space.
 */
public final class TargetSolutionService {

    private final KnowledgeLedger ledger;
    private final DiscoveredSubsystems discovered;
    private final TargetSolutionTuning tuning;
    private final ScienceMarks marks;
    private final TacticalFocus focus;

    /**
     * @param ledger the authoritative knowledge ledger
     * @param discovered what each observer's analyses resolved
     * @param tuning how knowledge becomes lock quality
     */
    public TargetSolutionService(
            KnowledgeLedger ledger,
            DiscoveredSubsystems discovered,
            TargetSolutionTuning tuning) {
        this(ledger, discovered, tuning, new ScienceMarks());
    }

    /**
     * @param ledger the authoritative knowledge ledger
     * @param discovered what each observer's analyses resolved
     * @param tuning how knowledge becomes lock quality
     * @param marks what each ship's Science seats marked for its gunners (plan 3.4)
     */
    public TargetSolutionService(
            KnowledgeLedger ledger,
            DiscoveredSubsystems discovered,
            TargetSolutionTuning tuning,
            ScienceMarks marks) {
        this(ledger, discovered, tuning, marks, ship -> Optional.empty());
    }

    public TargetSolutionService(KnowledgeLedger ledger, DiscoveredSubsystems discovered,
            TargetSolutionTuning tuning, ScienceMarks marks,
            java.util.function.Function<dev.voidcraft.model.ship.ShipKey,
                    Optional<dev.voidcraft.model.space.ShipFrame>> frames) {
        this.focus = new TacticalFocus(Objects.requireNonNull(frames, "frames"));
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.discovered = Objects.requireNonNull(discovered, "discovered");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.marks = Objects.requireNonNull(marks, "marks");
    }

    /** @return every ship's Science marks */
    public ScienceMarks marks() {
        return marks;
    }

    /**
     * The contacts one seat's own sensors hold and rate hostile, nearest a point first: what ADR-0093's
     * {@code EVERY_HOSTILE} fires at beside the seat's designation. Only the seat's own knowledge is read,
     * and only a relation it has been disclosed; a contact it has not classified is not in the list.
     *
     * @param context the seat's observer
     * @param from where distances are measured from, the firing ship's position
     * @param limit the most to return
     * @return their tokens, nearest first
     */
    public List<ContactToken> hostileContacts(ObserverContext context, WorldPoint from, int limit) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(from, "from");
        List<ContactRecord> hostile = new ArrayList<>();
        ledger.knowledgeOf(context.id()).ifPresent(knowledge -> {
            for (ContactRecord record : knowledge.contacts()) {
                if (record.state().plotted() && hostile(record)) {
                    hostile.add(record);
                }
            }
        });
        hostile.sort(Comparator.comparingDouble((ContactRecord record) -> record.estimate().position().distanceTo(from))
                .thenComparingLong(record -> record.token().value()));
        List<ContactToken> tokens = new ArrayList<>(Math.min(limit, hostile.size()));
        for (int index = 0; index < hostile.size() && index < limit; index++) {
            tokens.add(hostile.get(index).token());
        }
        return List.copyOf(tokens);
    }

    private static boolean hostile(ContactRecord record) {
        for (BelievedField field : record.believed()) {
            if (field.field() == KnowledgeField.IFF_RELATION && field.value() instanceof DisclosedValue.Bucket bucket) {
                return IffRelation.of(bucket).filter(relation -> relation == IffRelation.HOSTILE).isPresent();
            }
        }
        return false;
    }

    /**
     * The solution for one observer's designation.
     *
     * @param context who is designating
     * @param designation what they designated
     * @param now the current tick
     * @return the solution, or why there is none
     */
    public TargetSelection solve(
            ObserverContext context, TargetDesignation designation, TickStamp now) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(designation, "designation");
        Objects.requireNonNull(now, "now");
        Optional<ContactRecord> held = ledger.resolve(context.id(), designation.contact());
        if (held.isEmpty()) {
            return TargetSelection.refused(TargetRefusal.CONTACT_UNAVAILABLE);
        }
        ContactRecord record = held.get();
        if (!record.state().plotted() || record.tier() == ScanTier.NONE) {
            return TargetSelection.refused(TargetRefusal.CONTACT_NOT_PLOTTED);
        }
        AimSpec aim = designation.aim();
        if (aim instanceof AimSpec.Subsystem subsystem) {
            return subsystem(context, record, subsystem.index(), now);
        }
        if (aim instanceof AimSpec.SystemClass || aim instanceof AimSpec.Salvo) {
            List<SubsystemAimPoint> entries = entriesOf(context, record, aim, now);
            if (entries.isEmpty()) {
                return TargetSelection.refused(TargetRefusal.SUBSYSTEM_UNAVAILABLE);
            }
            var part = ledger.knowledgeOf(context.id())
                    .map(seat -> focus.choose(seat, designation, record, entries)).orElse(entries.get(0));
            return TargetSelection.of(solutionOf(record, Optional.of(part), now));
        }
        if (aim instanceof AimSpec.ScienceMark) {
            OptionalInt marked = markedIndex(context, record);
            if (marked.isEmpty()) {
                return TargetSelection.refused(TargetRefusal.SUBSYSTEM_UNAVAILABLE);
            }
            return subsystem(context, record, marked.getAsInt(), now);
        }
        // CENTRE and AREA: an area is box geometry, which every seat that solved the contact holds (plan 3.2).
        return TargetSelection.of(solutionOf(record, Optional.empty(), now));
    }

    /**
     * Every entry a {@code SYSTEM} aim may lay on (plan 3.4): each subsystem of its class the seat's own analysis
     * resolved and the seat is entitled to, in the analysis's order. The caller chooses the one that bears. Empty for
     * any
     * other aim, for a contact the seat does not hold, and for a seat that was told no entry of the class; the caller
     * cannot tell those apart, which is the point.
     *
     * @param context the seat's observer
     * @param designation its designation
     * @param now the current tick
     * @return the entries, possibly none
     */
    public List<SubsystemAimPoint> systemEntries(
            ObserverContext context, TargetDesignation designation, TickStamp now) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(designation, "designation");
        Objects.requireNonNull(now, "now");
        if (!(designation.aim() instanceof AimSpec.SystemClass)
                && !(designation.aim() instanceof AimSpec.Salvo)) {
            return List.of();
        }
        Optional<ContactRecord> held = ledger.resolve(context.id(), designation.contact());
        if (held.isEmpty() || !held.get().state().plotted() || held.get().tier() == ScanTier.NONE) {
            return List.of();
        }
        return entriesOf(context, held.get(), designation.aim(), now);
    }

    private List<SubsystemAimPoint> entriesOf(
            ObserverContext context, ContactRecord record, AimSpec aim, TickStamp now) {
        AimSpec.Salvo order = aim instanceof AimSpec.Salvo salvo ? salvo : null;
        if (order != null && order.mixed() && order.selectedSet().isEmpty()) {
            return List.of();
        }
        var required = order == null ? new java.util.BitSet() : order.selectedSet();
        Optional<DiscoveredSubsystems.Discovery> discovery = discovered.discoveryOf(context.id(), record.target());
        if (discovery.isEmpty()) {
            return List.of();
        }
        int analysisAge = ageOf(discovery.get(), now);
        if (order != null && order.networkIndex() != 0) {
            return networkEntries(context, record, order, discovery.get(), analysisAge, now);
        }
        List<SubsystemAimPoint> entries = new ArrayList<>();
        for (SubsystemIdentity identity : discovery.get().subsystems()) {
            boolean selected = order == null
                    ? ((AimSpec.SystemClass) aim).system().covers(identity.subsystemClass())
                    : order.matches(identity.index(), identity.subsystemClass());
            if (selected && entitled(context, identity)) {
                if (identity.index() < 16) {
                    required.clear(identity.index());
                }
                if (order != null && !order.destroy() && offline(record, identity.index())) {
                    continue;
                }
                entries.add(aimPointOf(identity, analysisAge));
            }
        }
        if (order != null && !record.spoofed() && analysisAge <= tuning.analysisFreshTicks()
                && SurveyDetail.admits(record.tier(), context.grants())) {
            var detail = discovered.detailOf(context.id(), record.target(), record.lastObserved());
            if (order.mapVersion() != 0 && order.mapVersion() != detail.version()) {
                return List.of();
            }
            for (var row : detail.cells()) {
                var part = row.identity();
                int held = row.observed() < 0 ? analysisAge
                        : (int) Math.min(Integer.MAX_VALUE, Math.max(0L, now.tick() - row.observed()));
                if (held <= tuning.analysisFreshTicks() && entitled(context, part)
                        && order.matches(part.index(), part.subsystemClass(), row.function())) {
                    required.clear(part.index());
                    if (order.destroy() || row.percent() > 0) {
                        entries.add(aimPointOf(part, held, detail.version()));
                    }
                }
            }
        } else if (order != null && order.mapVersion() != 0) {
            return List.of();
        }
        if (!required.isEmpty()) {
            return List.of();
        }
        if (order != null && order.whole()) {
            entries.sort(java.util.Comparator.comparingInt(entry -> order.shipPriority(entry.subsystemClass())));
        }
        return List.copyOf(entries);
    }

    private List<SubsystemAimPoint> networkEntries(ObserverContext context, ContactRecord record, AimSpec.Salvo order,
            DiscoveredSubsystems.Discovery discovery, int analysisAge, TickStamp now) {
        if (record.tier() != ScanTier.DEEP || record.spoofed() || analysisAge > tuning.analysisFreshTicks()
                || !record.lastObserved().equals(discovery.discoveredAt())
                || !DisclosureMatrix.INSTANCE.row(KnowledgeField.POWER_TOPOLOGY).admits(context.grants())) {
            return List.of();
        }
        Optional<PowerNetworkReading> selected = discovered.networkReadings(context.id(), record.target()).stream()
                .filter(reading -> reading.index() == order.networkIndex()
                        && reading.version() == order.networkVersion())
                .filter(reading -> record.believed().stream().anyMatch(field ->
                        field.field() == KnowledgeField.POWER_TOPOLOGY && field.value().equals(reading.encode())))
                .findFirst();
        if (selected.isEmpty()) {
            return List.of();
        }
        List<SubsystemAimPoint> entries = new ArrayList<>();
        for (SubsystemIdentity part : discovery.subsystems()) {
            SubsystemClass type = part.subsystemClass();
            if (part.index() >= 16 || (selected.get().members() & (1 << part.index())) == 0
                    || !entitled(context, part)) {
                continue;
            }
            if (type == SubsystemClass.POWER_PLANT || type == SubsystemClass.POWER_STORAGE
                    || (order.destroy() && type == SubsystemClass.POWER)) {
                if (order.destroy() || !offline(record, part.index())) {
                    entries.add(aimPointOf(part, analysisAge));
                }
            }
        }
        if (SurveyDetail.admits(record.tier(), context.grants())) {
            var detail = discovered.detailOf(context.id(), record.target(), record.lastObserved());
            for (var cell : detail.cells()) {
                var part = cell.identity();
                long age = cell.observed() < 0 ? analysisAge : now.tick() - cell.observed();
                if (age < 0 || age > tuning.analysisFreshTicks() || !entitled(context, part)
                        || discovered.networkOf(context.id(), record.target(), record.lastObserved(), cell)
                        != order.networkIndex()) {
                    continue;
                }
                var type = part.subsystemClass();
                if ((type == SubsystemClass.POWER_PLANT || type == SubsystemClass.POWER_STORAGE
                        || order.destroy() && type == SubsystemClass.POWER)
                        && (order.destroy() || cell.percent() > 0)) {
                    entries.add(aimPointOf(part, (int) age, detail.version()));
                }
            }
        }
        entries.sort(Comparator.comparingInt(entry -> order.shipPriority(entry.subsystemClass())));
        return List.copyOf(entries);
    }

    private static boolean offline(ContactRecord record, int index) {
        for (var field : record.believed()) {
            if (field.field() == dev.voidcraft.model.sensor.KnowledgeField.SUBSYSTEM_HEALTH && index-- == 0) {
                return field.value() instanceof dev.voidcraft.model.sensor.DisclosedValue.Exact hp && hp.value() == 0;
            }
        }
        return false;
    }

    /**
     * Marks one part of a contact for this seat's ship's gunners, or clears the mark (plan 3.4,
     * {@code voidcraft:sensor.mark_subsystem}). Only a seat holding {@code SENSORS} may mark, and only a part its own
     * analysis resolved.
     *
     * @param context the marking seat's observer
     * @param contact the seat's own token for the contact
     * @param index the part's index in the seat's own analysis, empty to clear
     * @param now the current tick
     * @return whether the mark was set or cleared
     */
    public boolean mark(ObserverContext context, ContactToken contact, OptionalInt index, TickStamp now) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(index, "index");
        Objects.requireNonNull(now, "now");
        if (!context.grants().contains(CommandDomain.SENSORS)) {
            return false;
        }
        Optional<ContactRecord> held = ledger.resolve(context.id(), contact);
        if (held.isEmpty()) {
            return false;
        }
        if (index.isEmpty()) {
            marks.clear(context.ship(), held.get().target());
            return true;
        }
        Optional<SubsystemIdentity> part = discovered.resolve(context.id(), held.get().target(), index.getAsInt());
        if (part.isEmpty()) {
            return false;
        }
        marks.mark(context.ship(), held.get().target(), part.get().component());
        return true;
    }

    /**
     * The parts of one contact this seat's own analysis resolved and its role was told of, by index, in index order
     * (plan 3.1): what the Target page's part keys step through and Science's MARK key marks.
     *
     * @param context the seat's observer
     * @param contact the seat's own token for the contact
     * @return the indices, empty when the seat does not hold the contact or was told of no part
     */
    public List<Integer> toldParts(ObserverContext context, ContactToken contact) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(contact, "contact");
        Optional<ContactRecord> held = ledger.resolve(context.id(), contact);
        if (held.isEmpty()) {
            return List.of();
        }
        Optional<DiscoveredSubsystems.Discovery> discovery = discovered.discoveryOf(context.id(), held.get().target());
        if (discovery.isEmpty()) {
            return List.of();
        }
        List<Integer> told = new java.util.ArrayList<>(discovery.get().subsystems().size());
        for (SubsystemIdentity identity : discovery.get().subsystems()) {
            // Told, not discovered: the same entitlement a designation of the part is checked against.
            if (entitled(context, identity)) {
                told.add(identity.index());
            }
        }
        java.util.Collections.sort(told);
        return List.copyOf(told);
    }

    /**
     * The index, in this seat's own analysis, of the part its ship's Science marked on this contact.
     *
     * @param context the seat's observer
     * @param record its contact
     * @return the index, empty when nothing is marked or the seat was never told of the marked part
     */
    public OptionalInt markedIndex(ObserverContext context, ContactRecord record) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(record, "record");
        Optional<ComponentKey> marked = marks.markOf(context.ship(), record.target());
        Optional<DiscoveredSubsystems.Discovery> discovery = discovered.discoveryOf(context.id(), record.target());
        if (marked.isEmpty() || discovery.isEmpty()) {
            return OptionalInt.empty();
        }
        for (SubsystemIdentity identity : discovery.get().subsystems()) {
            if (identity.component().equals(marked.get())) {
                return OptionalInt.of(identity.index());
            }
        }
        return OptionalInt.empty();
    }

    private static int ageOf(DiscoveredSubsystems.Discovery discovery, TickStamp now) {
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, now.tick() - discovery.discoveredAt().tick()));
    }

    private static SubsystemAimPoint aimPointOf(SubsystemIdentity identity, int analysisAge) {
        return aimPointOf(identity, analysisAge, 0);
    }

    private static SubsystemAimPoint aimPointOf(SubsystemIdentity identity, int analysisAge, int surveyVersion) {
        return new SubsystemAimPoint(
                identity.index(),
                identity.component(),
                identity.revision(),
                identity.subsystemClass(),
                identity.cell(),
                analysisAge,
                surveyVersion);
    }

    private TargetSelection subsystem(
            ObserverContext context, ContactRecord record, int index, TickStamp now) {
        Optional<DiscoveredSubsystems.Discovery> discovery =
                discovered.discoveryOf(context.id(), record.target());
        Optional<SubsystemIdentity> resolved =
                discovered.resolve(context.id(), record.target(), index);
        if (discovery.isEmpty() || resolved.isEmpty() || !entitled(context, resolved.get())) {
            // One refusal for all three. See TargetRefusal.SUBSYSTEM_UNAVAILABLE: telling them
            // apart lets an observer walk the index space and count a target's subsystems, which
            // is an analysis-tier, role-gated quantity arriving through the refusal channel.
            return TargetSelection.refused(TargetRefusal.SUBSYSTEM_UNAVAILABLE);
        }
        SubsystemAimPoint aim = aimPointOf(resolved.get(), ageOf(discovery.get(), now));
        return TargetSelection.of(solutionOf(record, Optional.of(aim), now));
    }

    /**
     * Whether this observer's role earned the field that actually carried this subsystem.
     *
     * <p>The check is against the disclosure that happened, recorded on {@link SubsystemIdentity} at scan time, rather
     * than against the subsystem's coordinates. Matching coordinates looks equivalent and is not: the component
     * registry
     * does not enforce one component per cell, so a generator sharing a cell with a weapon mount would be authorised by
     * the mount's disclosure. Every identity of an analysis is carried by {@code SUBSYSTEM_CELLS}, and a mount or a
     * weak
     * point also by its own field.
     *
     * <p>The answer is the disclosure matrix's own gate, never a second table: a role {@code SUBSYSTEM_CELLS} admits
     * may name any part (Science, and since the targeting plan's rule R2 Tactical, which the matrix admits wherever it
     * admits
     * Science); a role admitted only to {@code WEAPON_MOUNT_CELLS} or {@code STRUCTURAL_WEAKNESS} may name what those
     * carried; a role holding neither may name nothing.
     */
    private static boolean entitled(ObserverContext context, SubsystemIdentity identity) {
        DisclosureMatrix matrix = DisclosureMatrix.INSTANCE;
        if (matrix.row(KnowledgeField.SUBSYSTEM_CELLS).admits(context.grants())) {
            return true;
        }
        return (identity.disclosedAsMount() && matrix.row(KnowledgeField.WEAPON_MOUNT_CELLS).admits(context.grants()))
                || (identity.disclosedAsWeakness()
                        && matrix.row(KnowledgeField.STRUCTURAL_WEAKNESS).admits(context.grants()));
    }

    private TargetSolution solutionOf(
            ContactRecord record, Optional<SubsystemAimPoint> aim, TickStamp now) {
        int age = record.ageTicks(now);
        int quality = qualityPermille(record, age);
        if (aim.isPresent() && aim.get().stale(tuning.analysisFreshTicks())) {
            quality = (int) ((long) quality * tuning.stalenessPenaltyPermille() / 1000L);
        }
        return new TargetSolution(
                record.target(),
                record.token(),
                record.tier(),
                record.confidence(),
                age,
                record.estimate().position(),
                record.estimate().velocity(),
                record.estimate().positionSigmaMetres(),
                record.estimate().sizeMetres(),
                new LockQuality(quality),
                aim,
                now);
    }

    /**
     * How good a firing solution this knowledge supports.
     *
     * <p>Confidence, aged, and then capped by the tier. The cap is what makes scanning worth the
     * time: no amount of confidence in a bare detection produces the solution a classification
     * does, so a ship that shoots at things it has not looked at shoots badly however recently it
     * saw them.
     *
     * @param record the observer's contact
     * @param ageTicks how old the observation behind it is
     * @return quality in permille, 0 to 1000
     */
    public int qualityPermille(ContactRecord record, int ageTicks) {
        Objects.requireNonNull(record, "record");
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        long freshness = Math.max(0L, 1000L - (long) ageTicks * tuning.freshnessDecayPerTick());
        long quality = (long) record.confidence().permille() * freshness / 1000L;
        return (int) Math.max(0L, Math.min(ceilingOf(record.tier()), quality));
    }

    private long ceilingOf(ScanTier tier) {
        return switch (tier) {
            case NONE -> 0L;
            case BASIC -> tuning.basicCeilingPermille();
            case BETTER -> tuning.betterCeilingPermille();
            case DEEP -> tuning.deepCeilingPermille();
        };
    }
}
