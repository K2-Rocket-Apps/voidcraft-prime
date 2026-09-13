package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.station.StationSession;
import java.util.Objects;
import java.util.Optional;

/**
 * Which observer a seated crew member is.
 *
 * <p>A station command arrives with a session, and the session <em>is</em> the seat. Resolving by
 * the session rather than by the actor and ship is what makes this correct, and resolving by the
 * pair was a real defect: nothing stops one player holding two open sessions at two consoles within
 * proximity, so a Tactical command from a player also seated at Science resolved to whichever
 * observer the ledger happened to iterate first. The command was then evaluated against the wrong
 * seat's knowledge, entitlement, and discovery mapping — and the designation it stored was filed
 * under an observer that standing up from the Tactical console would never retire. ADR-0031's
 * "knowledge belongs to a seat" holds only if the lookup is by seat.
 *
 * <p>{@link #ofLedger} is the production binding, and it deliberately resolves out of the ledger's
 * own registration rather than out of a second table. An observer the ledger does not know about
 * holds no contacts, so a command resolved against a separate directory would be a command acting
 * on knowledge that does not exist. It re-checks the actor and ship against the session as well, so
 * an observer id that resolves to somebody else's seat is refused rather than used.
 */
@FunctionalInterface
public interface ObserverDirectory {

    /**
     * The observer seated at the station this command came from.
     *
     * @param session the resolved station session the command was admitted under
     * @return their observer context, empty when that seat holds no knowledge
     */
    Optional<ObserverContext> observerFor(StationSession session);

    /**
     * The production binding: whoever the ledger has registered for that session.
     *
     * @param ledger the authoritative knowledge ledger
     * @return a directory backed by it
     */
    static ObserverDirectory ofLedger(KnowledgeLedger ledger) {
        Objects.requireNonNull(ledger, "ledger");
        return session -> {
            Objects.requireNonNull(session, "session");
            return ledger.knowledgeOf(new ObserverId(session.key().session()))
                    .map(ObserverKnowledge::context)
                    .filter(context -> context.actor().equals(session.actor())
                            && context.ship().equals(session.ship())
                            && context.role().equals(session.role()));
        };
    }
}
