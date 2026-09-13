package dev.voidcraft.domain.targeting;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SubsystemIdentity;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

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

    /** The fields whose entries name a ship-local cell, and therefore something aimable. */
    private static final Set<KnowledgeField> AIMABLE_CELL_FIELDS = EnumSet.of(
            KnowledgeField.WEAPON_MOUNT_CELLS,
            KnowledgeField.SUBSYSTEM_CELLS,
            KnowledgeField.STRUCTURAL_WEAKNESS);

    private final KnowledgeLedger ledger;
    private final DiscoveredSubsystems discovered;
    private final ComponentRegistry registry;
    private final TargetSolutionTuning tuning;

    /**
     * @param ledger the authoritative knowledge ledger
     * @param discovered what each observer's analyses resolved
     * @param registry the authoritative component registry, for checking a subsystem is still there
     * @param tuning how knowledge becomes lock quality
     */
    public TargetSolutionService(
            KnowledgeLedger ledger,
            DiscoveredSubsystems discovered,
            ComponentRegistry registry,
            TargetSolutionTuning tuning) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.discovered = Objects.requireNonNull(discovered, "discovered");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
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
        Optional<SubsystemIdentity> resolved =
                discovered.resolve(context.id(), record.target(), index);
        if (resolved.isEmpty()) {
            return TargetSelection.refused(TargetRefusal.SUBSYSTEM_NOT_DISCOVERED);
        }
        SubsystemIdentity identity = resolved.get();
        if (!entitled(record, context, identity.cell())) {
            return TargetSelection.refused(TargetRefusal.SUBSYSTEM_NOT_ENTITLED);
        }
        ComponentResult<ComponentRecord> live = registry.get(identity.component(), record.target());
        Optional<ComponentRecord> component = live.value();
        if (component.isEmpty()) {
            return TargetSelection.refused(TargetRefusal.SUBSYSTEM_GONE);
        }
        long current = component.get().revision().value();
        SubsystemAimPoint aim = new SubsystemAimPoint(
                index,
                identity.component(),
                identity.revision(),
                component.get().revision(),
                identity.subsystemClass(),
                identity.cell(),
                current != identity.revision().value());
        return TargetSelection.of(solutionOf(record, Optional.of(aim), now));
    }

    /**
     * Whether this observer holds a disclosed cell that matches the subsystem they are naming.
     *
     * <p>The check reads the observer's own believed values rather than the target's truth, which
     * is what makes it safe: ADR-0031 Decision D3 guarantees the store holds nothing unearned, so a
     * match here means the observer was genuinely told that cell, under a field their role allows.
     */
    private static boolean entitled(ContactRecord record, ObserverContext context, BlockCell cell) {
        for (BelievedField believed : record.believed()) {
            if (!AIMABLE_CELL_FIELDS.contains(believed.field())) {
                continue;
            }
            Optional<CommandDomain> required =
                    DisclosureMatrix.INSTANCE.row(believed.field()).requiredDomain();
            if (required.isPresent() && !context.grants().contains(required.get())) {
                continue;
            }
            if (!(believed.value() instanceof DisclosedValue.Vector vector)) {
                continue;
            }
            if (vector.x() == cell.x() && vector.y() == cell.y() && vector.z() == cell.z()) {
                return true;
            }
        }
        return false;
    }

    private TargetSolution solutionOf(
            ContactRecord record, Optional<SubsystemAimPoint> aim, TickStamp now) {
        int age = record.ageTicks(now);
        int quality = qualityPermille(record, age);
        if (aim.isPresent() && aim.get().stale()) {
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
