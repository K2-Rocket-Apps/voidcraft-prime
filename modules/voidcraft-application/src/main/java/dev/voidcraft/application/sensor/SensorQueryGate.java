package dev.voidcraft.application.sensor;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ContactQuery;
import dev.voidcraft.contract.sensor.ContactQueryResponse;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.KnowledgeRefusal;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The permission, rate, and staleness boundary in front of contact detail queries.
 *
 * <p>ADR-0002 fixes the order and this class follows it. The observer is resolved from the
 * authenticated session; the rate window is checked; and only then is any authoritative state
 * read, so a rate-limited caller has learned nothing, because nothing was looked up. The payload's
 * shape stage is discharged before the gate is entered rather than inside it: a malformed query
 * cannot be constructed, because {@link ContactQuery}'s own constructor refuses an empty field
 * set, an over-long one, and a negative version. A stage enforced by a type is stronger than a
 * stage enforced by a check, but it is worth saying where it happens.
 *
 * <p>Every refusal that could distinguish "no such contact" from "not yours" is merged into
 * {@link KnowledgeRefusal#CONTACT_UNAVAILABLE}. A token belonging to another observer and a token
 * belonging to nobody produce the same answer, so token guessing yields no signal at all.
 *
 * <p>Rate state is allocated only after the observer resolves, so an unauthenticated flood cannot
 * fill the bounded map.
 */
@CalledOn(ThreadRole.GAME)
public final class SensorQueryGate {

    private final KnowledgeLedger ledger;
    private final ContactDisclosure disclosure;
    private final int queriesPerTick;
    private final int maximumObservers;
    private final Map<ObserverId, RateWindow> windows = new LinkedHashMap<>();

    /**
     * @param ledger the authoritative knowledge
     * @param disclosure how a record becomes a projection, supplied by the composition root
     * @param queriesPerTick how many queries one observer may make per tick, positive
     * @param maximumObservers how many observers may hold rate state, positive
     */
    public SensorQueryGate(
            KnowledgeLedger ledger,
            ContactDisclosure disclosure,
            int queriesPerTick,
            int maximumObservers) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.disclosure = Objects.requireNonNull(disclosure, "disclosure");
        if (queriesPerTick < 1 || maximumObservers < 1) {
            throw new IllegalArgumentException("query rate limits must be positive");
        }
        this.queriesPerTick = queriesPerTick;
        this.maximumObservers = maximumObservers;
    }

    /**
     * Answers one query.
     *
     * @param observer the observer the session resolved to, never a value from the wire
     * @param query the client's request
     * @param now the current tick
     * @return the disclosed contact or a reason
     */
    public ContactQueryResponse query(ObserverId observer, ContactQuery query, TickStamp now) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(now, "now");
        KnowledgeRefusal limited = admit(observer, now);
        if (limited != null) {
            return ContactQueryResponse.refused(limited);
        }
        Optional<ObserverKnowledge> knowledge = ledger.knowledgeOf(observer);
        if (knowledge.isEmpty()) {
            return ContactQueryResponse.refused(KnowledgeRefusal.NO_SUCH_OBSERVER);
        }
        if (query.acknowledgedVersion() > knowledge.get().version()) {
            return ContactQueryResponse.refused(KnowledgeRefusal.STALE_VERSION);
        }
        Optional<ContactRecord> record = ledger.resolve(observer, query.token());
        if (record.isEmpty()) {
            return ContactQueryResponse.refused(KnowledgeRefusal.CONTACT_UNAVAILABLE);
        }
        Optional<ContactProjection> projection =
                disclosure.disclose(record.get(), knowledge.get().context(), now);
        if (projection.isEmpty()) {
            return ContactQueryResponse.refused(KnowledgeRefusal.CONTACT_UNAVAILABLE);
        }
        if (query.requested().stream().noneMatch(projection.get()::carries)) {
            return ContactQueryResponse.refused(KnowledgeRefusal.NOT_DISCLOSED);
        }
        return ContactQueryResponse.allowed(projection.get());
    }

    /**
     * Releases rate state when a session closes.
     *
     * @param observer the observer
     */
    public void release(ObserverId observer) {
        windows.remove(Objects.requireNonNull(observer, "observer"));
    }

    /** @return how many observers currently hold rate state */
    public int trackedObservers() {
        return windows.size();
    }

    private KnowledgeRefusal admit(ObserverId observer, TickStamp now) {
        RateWindow window = windows.get(observer);
        if (window == null) {
            if (windows.size() >= maximumObservers) {
                return KnowledgeRefusal.RATE_LIMITED;
            }
            window = new RateWindow(now.tick());
            windows.put(observer, window);
        }
        if (window.tick != now.tick()) {
            window.tick = now.tick();
            window.used = 0;
        }
        if (window.used >= queriesPerTick) {
            return KnowledgeRefusal.RATE_LIMITED;
        }
        window.used++;
        return null;
    }

    private static final class RateWindow {

        private long tick;
        private int used;

        private RateWindow(long tick) {
            this.tick = tick;
        }
    }
}
