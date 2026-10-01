package dev.voidcraft.domain.targeting;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SubsystemIdentity;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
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

    /**
     * @param ledger the authoritative knowledge ledger
     * @param discovered what each observer's analyses resolved
     * @param tuning how knowledge becomes lock quality
     */
    public TargetSolutionService(
            KnowledgeLedger ledger,
            DiscoveredSubsystems discovered,
            TargetSolutionTuning tuning) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.discovered = Objects.requireNonNull(discovered, "discovered");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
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
        OptionalInt index = designation.subsystemIndex();
        if (index.isEmpty()) {
            return TargetSelection.of(solutionOf(record, Optional.empty(), now));
        }
        return subsystem(context, record, index.getAsInt(), now);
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
        SubsystemIdentity identity = resolved.get();
        int analysisAge = (int) Math.max(0L,
                Math.min(Integer.MAX_VALUE, now.tick() - discovery.get().discoveredAt().tick()));
        SubsystemAimPoint aim = new SubsystemAimPoint(
                index,
                identity.component(),
                identity.revision(),
                identity.subsystemClass(),
                identity.cell(),
                analysisAge);
        return TargetSelection.of(solutionOf(record, Optional.of(aim), now));
    }

    /**
     * Whether this observer's role earned the field that actually carried this subsystem.
     *
     * <p>The check is against the disclosure that happened, recorded on {@link SubsystemIdentity}
     * at scan time, rather than against the subsystem's coordinates. Matching coordinates looks
     * equivalent and is not: the component registry does not enforce one component per cell, so a
     * generator sharing a cell with a weapon mount was authorised by the mount's disclosure, and a
     * Tactical officer could aim at — and be told the class of — a reactor they were never told
     * existed.
     *
     * <p>The split falls out of ADR-0031's matrix rather than restating it. {@code SENSORS} earns
     * {@code SUBSYSTEM_CELLS}, which carries every component the analysis resolved, so Science may
     * name any of them. {@code WEAPONS} earns {@code WEAPON_MOUNT_CELLS} and
     * {@code STRUCTURAL_WEAKNESS}, so Tactical may name a mount or a weak point and nothing else.
     * A role holding neither may name nothing.
     */
    private static boolean entitled(ObserverContext context, SubsystemIdentity identity) {
        if (context.grants().contains(CommandDomain.SENSORS)) {
            return true;
        }
        return context.grants().contains(CommandDomain.WEAPONS)
                && (identity.disclosedAsMount() || identity.disclosedAsWeakness());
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
