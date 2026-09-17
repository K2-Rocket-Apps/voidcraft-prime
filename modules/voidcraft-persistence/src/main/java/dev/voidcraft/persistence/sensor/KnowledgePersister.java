package dev.voidcraft.persistence.sensor;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.domain.sensor.ContactValue;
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
 * all, and what survives is then held to the live tier's contact and deep-contact caps, because a
 * snapshot taken at a larger tier must not be able to hand an observer a set the current tier
 * cannot afford to replicate.
 *
 * <p>A reconnect into a different seat is a reseat by another route, and it has the same outcome:
 * nothing is restored. Knowledge belongs to an observer in a role, and the alternative — quietly
 * reattaching a Science officer's analysis to a Helm seat — is exactly the laundering the
 * disclosure matrix exists to prevent. This is why {@link KnowledgeSnapshot} records the granted
 * domains and the alliance rather than only the observer and the ship.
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
            if (DecoyIdentity.isDecoy(record.target())) {
                // A decoy is not saved. The projection behind it is server-side and is not
                // persisted, so a restored decoy is a track nothing can ever renew, and its
                // reserved key is one the store will hand out again after a restart — which would
                // silently refresh the old record instead of acquiring, reusing its token and its
                // accumulated hold time. Dropping it on save is also what the crew sees anyway: a
                // contact that was there before the restart and has since gone stale.
                continue;
            }
            contacts.add(record);
            ages.add(record.ageTicks(now));
        }
        ObserverContext context = knowledge.context();
        return new KnowledgeSnapshot(
                context.id(),
                context.ship(),
                context.grants(),
                context.alliance(),
                knowledge.version(),
                contacts,
                ages);
    }

    /**
     * Restores a snapshot into a live knowledge set.
     *
     * <p>The restored set continues the saved version rather than restarting at zero. A version
     * that goes backwards silently breaks the delta channel: a client that acknowledged version
     * six would be told nothing until the counter climbed past it again, and would go on drawing
     * contacts the server had already dropped.
     *
     * @param snapshot the saved knowledge
     * @param context the observer's current context, which must be the same observer on the same
     *     ship the snapshot was taken on
     * @param budget the tier's per-observer ceiling
     * @param now the current tick
     * @param gapTicks how many ticks the observer was away, non-negative
     * @return the restored knowledge, empty of contacts when the observer came back to a different
     *     seat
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
        ObserverKnowledge knowledge =
                new ObserverKnowledge(context, budget, policy, snapshot.version());
        if (!sameSeat(snapshot, context)) {
            return knowledge;
        }
        for (ContactRecord restored : surviving(snapshot, budget, now, gapTicks)) {
            knowledge.put(restored, now);
        }
        return knowledge;
    }

    /**
     * Whether the observer came back to the seat the knowledge was earned in.
     *
     * <p>Grants rather than the role identity, because the grants are what the disclosure matrix
     * actually gates on: two roles that hold the same domains may hold each other's knowledge.
     */
    private static boolean sameSeat(KnowledgeSnapshot snapshot, ObserverContext context) {
        return snapshot.grants().equals(context.grants())
                && snapshot.alliance() == context.alliance();
    }

    /**
     * Ages every saved contact, drops what the gap forgot, and holds the rest to the live caps.
     *
     * <p>The caps are applied by value, so a set restored into a smaller tier keeps its best
     * contacts rather than whichever ones happened to be saved first, and the excess deep ones are
     * shed to {@link ScanTier#BETTER} rather than dropped — losing the analysis is better than
     * losing the contact, which is the same trade {@code KnowledgeLedger} makes on acquisition.
     */
    private List<ContactRecord> surviving(
            KnowledgeSnapshot snapshot, KnowledgeBudget budget, TickStamp now, int gapTicks) {
        List<ContactRecord> aged = new ArrayList<>(snapshot.contacts().size());
        for (int index = 0; index < snapshot.contacts().size(); index++) {
            ContactRecord saved = snapshot.contacts().get(index);
            int age = saturatingSum(snapshot.ageTicks().get(index), gapTicks);
            ContactState state = policy.stateAfter(age);
            if (state == ContactState.DROPPED) {
                continue;
            }
            ScanTier tier = policy.tierAfter(saved.observedTier(), age);
            aged.add(new ContactRecord(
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
                    saved.spoofed()));
        }
        aged.sort(ContactValue.byValue().reversed());
        List<ContactRecord> kept = new ArrayList<>(Math.min(aged.size(), budget.maximumContacts()));
        int deep = 0;
        for (ContactRecord record : aged) {
            if (kept.size() >= budget.maximumContacts()) {
                break;
            }
            ContactRecord admitted = record;
            if (record.tier() == ScanTier.DEEP) {
                if (deep >= budget.maximumDeepContacts()) {
                    admitted = record.shedTo(ScanTier.BETTER);
                } else {
                    deep++;
                }
            }
            kept.add(admitted);
        }
        return kept;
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

    /**
     * The observation tick a restored age corresponds to.
     *
     * <p>A server restart resets the tick counter, so {@code now} can be smaller than the age the
     * contact carries. Clamping at zero there would silently hand the contact back its youth —
     * reporting an age of three ticks and near-full confidence for a return that was two minutes
     * old — which is the opposite of what a relative age was stored for. A restore that the
     * current tick cannot express is refused instead, and the caller advances the clock or drops
     * the save.
     */
    private static TickStamp rebased(TickStamp now, int age) {
        if (now.tick() < age) {
            throw new IllegalArgumentException(
                    "cannot restore a contact aged " + age + " ticks at tick " + now.tick()
                            + "; the clock cannot express it");
        }
        return new TickStamp(now.tick() - age);
    }

    private static int saturatingSum(int age, int gap) {
        return (int) Math.min(Integer.MAX_VALUE, (long) age + gap);
    }

    private static List<BelievedField> believedWithin(ContactRecord saved, ScanTier tier) {
        List<BelievedField> kept = new ArrayList<>(saved.believed().size());
        for (BelievedField field : saved.believed()) {
            if (field.survivesAt(tier)) {
                kept.add(field);
            }
        }
        return List.copyOf(kept);
    }
}
