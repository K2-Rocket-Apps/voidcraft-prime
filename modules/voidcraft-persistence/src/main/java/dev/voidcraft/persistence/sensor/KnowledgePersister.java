package dev.voidcraft.persistence.sensor;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Saves and restores one observer's knowledge across a disconnect, a reload, or a restart.
 *
 * <p>Restoring is not replaying. A contact comes back with the age it had when it was saved plus
 * the gap the caller measured, so a player who logs back in after five minutes finds their
 * contacts where the decay policy says they should be — degraded, stale, or gone — rather than
 * exactly as they left them. Anything that would already have been forgotten is not restored at
 * all, which is also what keeps the restored set inside the tier's contact cap.
 *
 * <p>Restoring into a different seat is refused rather than silently downgraded. Knowledge belongs
 * to an observer in a role, and quietly reattaching a Science officer's deep intelligence to a
 * Helm seat would launder exactly the disclosure the matrix exists to gate.
 */
public final class KnowledgePersister {

    private final DecayPolicy policy;

    /**
     * @param policy the decay policy used to age restored contacts
     */
    public KnowledgePersister(DecayPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /**
     * Captures one observer's knowledge.
     *
     * @param knowledge the live knowledge
     * @param now the current tick
     * @return the snapshot
     */
    public KnowledgeSnapshot capture(ObserverKnowledge knowledge, TickStamp now) {
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(now, "now");
        List<ContactRecord> contacts = new ArrayList<>(knowledge.size());
        List<Integer> ages = new ArrayList<>(knowledge.size());
        for (ContactRecord record : knowledge.contacts()) {
            contacts.add(record);
            ages.add(record.ageTicks(now));
        }
        return new KnowledgeSnapshot(
                knowledge.context().id(),
                knowledge.context().ship(),
                knowledge.version(),
                contacts,
                ages);
    }

    /**
     * Restores a snapshot into a live knowledge set.
     *
     * @param snapshot the saved knowledge
     * @param context the observer's current context, which must be the same observer on the same
     *     ship the snapshot was taken on
     * @param budget the tier's per-observer ceiling
     * @param now the current tick
     * @param gapTicks how many ticks the observer was away, non-negative
     * @return the restored knowledge
     */
    public ObserverKnowledge restore(
            KnowledgeSnapshot snapshot,
            ObserverContext context,
            KnowledgeBudget budget,
            TickStamp now,
            int gapTicks) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(budget, "budget");
        Objects.requireNonNull(now, "now");
        if (gapTicks < 0) {
            throw new IllegalArgumentException("gap must not be negative, got " + gapTicks);
        }
        if (!snapshot.observer().equals(context.id())) {
            throw new IllegalArgumentException("a snapshot cannot be restored to another observer");
        }
        if (!snapshot.ship().equals(context.ship())) {
            throw new IllegalArgumentException(
                    "a snapshot cannot be restored onto another ship; that is a transfer, not a"
                            + " reconnect");
        }
        ObserverKnowledge knowledge = new ObserverKnowledge(context, budget, policy);
        for (int index = 0; index < snapshot.contacts().size(); index++) {
            ContactRecord saved = snapshot.contacts().get(index);
            int age = Math.min(Integer.MAX_VALUE - gapTicks, snapshot.ageTicks().get(index))
                    + gapTicks;
            ContactState state = policy.stateAfter(age);
            if (state == ContactState.DROPPED) {
                continue;
            }
            if (!state.projectable()) {
                continue;
            }
            ScanTier tier = policy.tierAfter(saved.observedTier(), age);
            ContactRecord restored = new ContactRecord(
                    saved.token(),
                    saved.target(),
                    aged(saved.state(), state),
                    tier,
                    saved.observedTier(),
                    saved.confidence(),
                    rebased(now, age),
                    saved.provenance(),
                    saved.share(),
                    saved.estimate(),
                    believedWithin(saved, tier),
                    0,
                    saved.spoofed());
            knowledge.put(restored, now);
        }
        return knowledge;
    }

    /**
     * A restored contact never comes back healthier than it was saved.
     *
     * <p>{@link DecayPolicy#stateAfter} answers "what does this age imply", and for a young age it
     * answers {@code TRACKED}. A contact saved as {@code ACQUIRING} is not promoted to a track by
     * having been reloaded: no observation happened while the observer was away. So a
     * {@code TRACKED} verdict means "no decay", not "a track", and the saved state stands.
     *
     * <p>Past that point the enum order is the decay order, so the worse of the two wins.
     */
    private static ContactState aged(ContactState saved, ContactState decayed) {
        if (decayed == ContactState.TRACKED) {
            return saved;
        }
        return decayed.ordinal() > saved.ordinal() ? decayed : saved;
    }

    private static TickStamp rebased(TickStamp now, int age) {
        return new TickStamp(Math.max(0L, now.tick() - age));
    }

    private static List<BelievedField> believedWithin(
            ContactRecord saved, ScanTier tier) {
        List<BelievedField> kept =
                new ArrayList<>(saved.believed().size());
        for (BelievedField field : saved.believed()) {
            if (field.survivesAt(tier)) {
                kept.add(field);
            }
        }
        return List.copyOf(kept);
    }
}
