package dev.voidcraft.diagnostics.sensor;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.KnowledgeRefusal;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The only way to read hidden sensor knowledge, and it is permissioned, rate-limited, and audited.
 *
 * <p>Every other reader in the stack goes through a projection. This one does not, so it is
 * deliberately awkward: it needs an operator the server has granted the capability to, it costs an
 * audit entry, and it is rate-limited per operator so a compromised admin account cannot enumerate
 * every observer's contacts in a tick.
 *
 * <p>Permission is checked before any rate state is allocated and before any observer is looked
 * up, so an unauthorised caller can neither fill the bounded map nor learn from the refusal whether
 * the observer they named exists.
 *
 * <p>The audit ring is bounded and drops oldest. An audit trail that can be grown without limit by
 * calling the thing it audits is a memory exhaustion path, and one that blocks when full turns an
 * observability feature into an availability risk.
 */
@CalledOn(ThreadRole.GAME)
public final class PermissionedKnowledgeInspector {

    private final KnowledgeLedger ledger;
    private final KnowledgeInspectionAuthority authority;
    private final int inspectionsPerTick;
    private final int maximumPrincipals;
    private final int auditCapacity;
    private final Map<String, RateWindow> windows = new LinkedHashMap<>();
    private final Deque<KnowledgeAuditEntry> audit = new ArrayDeque<>();

    /**
     * @param ledger the authoritative knowledge
     * @param authority the server-owned permission check
     * @param inspectionsPerTick how many inspections one operator may make per tick, positive
     * @param maximumPrincipals how many operators may hold rate state, positive
     * @param auditCapacity how many audit entries are retained, positive
     */
    public PermissionedKnowledgeInspector(
            KnowledgeLedger ledger,
            KnowledgeInspectionAuthority authority,
            int inspectionsPerTick,
            int maximumPrincipals,
            int auditCapacity) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.authority = Objects.requireNonNull(authority, "authority");
        if (inspectionsPerTick < 1 || maximumPrincipals < 1 || auditCapacity < 1) {
            throw new IllegalArgumentException("inspection limits must be positive");
        }
        this.inspectionsPerTick = inspectionsPerTick;
        this.maximumPrincipals = maximumPrincipals;
        this.auditCapacity = auditCapacity;
    }

    /**
     * Reads one observer's hidden knowledge.
     *
     * @param principal the authenticated operator
     * @param observer whose knowledge to read
     * @param now the current tick
     * @return the inspection, or a refusal that discloses nothing
     */
    public Response inspect(String principal, ObserverId observer, TickStamp now) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(now, "now");
        if (!authority.mayInspect(principal)) {
            return Response.refused(KnowledgeRefusal.CONTACT_UNAVAILABLE);
        }
        KnowledgeRefusal limited = admit(principal, now);
        if (limited != null) {
            return Response.refused(limited);
        }
        Optional<ObserverKnowledge> knowledge = ledger.knowledgeOf(observer);
        if (knowledge.isEmpty()) {
            return Response.refused(KnowledgeRefusal.NO_SUCH_OBSERVER);
        }
        List<KnowledgeInspection.ContactRow> rows = new ArrayList<>(knowledge.get().size());
        for (ContactRecord record : knowledge.get().contacts()) {
            rows.add(new KnowledgeInspection.ContactRow(
                    record.token(),
                    record.target(),
                    record.state(),
                    record.tier(),
                    record.observedTier(),
                    record.ageTicks(now),
                    record.believed().size(),
                    record.spoofed()));
        }
        record(new KnowledgeAuditEntry(principal, observer, now.tick(), rows.size()));
        return Response.allowed(new KnowledgeInspection(observer, rows));
    }

    /** @return the retained audit entries, oldest first */
    public List<KnowledgeAuditEntry> audit() {
        return List.copyOf(audit);
    }

    /**
     * Releases rate state when an operator session closes.
     *
     * @param principal the operator
     */
    public void release(String principal) {
        windows.remove(Objects.requireNonNull(principal, "principal"));
    }

    /** @return how many operators currently hold rate state */
    public int trackedPrincipals() {
        return windows.size();
    }

    private void record(KnowledgeAuditEntry entry) {
        if (audit.size() >= auditCapacity) {
            audit.removeFirst();
        }
        audit.addLast(entry);
    }

    /**
     * Admits one read against this principal's budget, or says why not.
     *
     * <p>The window advances on a <em>later</em> tick and is refused on an earlier one. Resetting
     * on any change, which is what this did, meant the budget held only for a caller that happened
     * to pass a monotonic tick: alternating between two values made every call a fresh window, so
     * an operator who chooses their own {@code TickStamp} had no limit at all. The class javadoc
     * promises a compromised account cannot enumerate every observer's contacts in a tick, and that
     * has to be a property of this method rather than of its callers' good manners.
     *
     * <p>{@code PermissionedCompartmentInspector} and {@code PermissionedLockInspector} already
     * refuse a replayed tick; this surface has the most sensitive payload of the three and was the
     * one that did not.
     *
     * <p>A replay is {@link KnowledgeRefusal#RATE_LIMITED} rather than a reason of its own, and
     * that is deliberate. {@code KnowledgeRefusal} is in {@code voidcraft-contract}'s
     * {@code ContactQueryResponse}, so a new constant would widen a network contract to describe a
     * condition only a server-side operator console can reach. It would also cut against that
     * enum's stated rule that every reason is uninformative. "Too many queries this tick" is in any
     * case exactly what a replayed tick is.
     */
    private KnowledgeRefusal admit(String principal, TickStamp now) {
        RateWindow window = windows.get(principal);
        if (window == null) {
            if (windows.size() >= maximumPrincipals) {
                return KnowledgeRefusal.RATE_LIMITED;
            }
            // A principal with no window is not replaying anything, so its first read is admitted
            // whatever tick it names.
            window = new RateWindow(now.tick());
            windows.put(principal, window);
        } else if (now.tick() < window.tick) {
            return KnowledgeRefusal.RATE_LIMITED;
        } else if (now.tick() > window.tick) {
            window.tick = now.tick();
            window.used = 0;
        }
        if (window.used >= inspectionsPerTick) {
            return KnowledgeRefusal.RATE_LIMITED;
        }
        window.used++;
        return null;
    }

    /**
     * An inspection or the reason there was none.
     *
     * @param inspection the hidden view, present when admitted
     * @param refusal why not, present otherwise
     */
    public record Response(
            Optional<KnowledgeInspection> inspection, Optional<KnowledgeRefusal> refusal) {

        public Response {
            Objects.requireNonNull(inspection, "inspection");
            Objects.requireNonNull(refusal, "refusal");
            if (inspection.isPresent() == refusal.isPresent()) {
                throw new IllegalArgumentException(
                        "a response is either an inspection or a refusal, never both or neither");
            }
        }

        /**
         * @param inspection the hidden view
         * @return an admitted response
         */
        public static Response allowed(KnowledgeInspection inspection) {
            return new Response(Optional.of(inspection), Optional.empty());
        }

        /**
         * @param refusal the reason
         * @return a refused response
         */
        public static Response refused(KnowledgeRefusal refusal) {
            return new Response(Optional.empty(), Optional.of(refusal));
        }
    }

    private static final class RateWindow {

        private long tick;
        private int used;

        private RateWindow(long tick) {
            this.tick = tick;
        }
    }
}
