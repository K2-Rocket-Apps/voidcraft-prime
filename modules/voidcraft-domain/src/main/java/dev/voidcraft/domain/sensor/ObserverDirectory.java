package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Which observer a seated crew member is.
 *
 * <p>A station command arrives with a session, and a session names an actor and a ship. Knowledge
 * is held by an observer, which ADR-0031 defines as that pair in that role. This is the lookup
 * between the two, and it exists as a named contract because getting it wrong is how one player's
 * contacts end up answering another player's command.
 *
 * <p>{@link #ofLedger} is the production binding, and it deliberately resolves out of the ledger's
 * own registration rather than out of a second table. An observer that the ledger does not know
 * about holds no contacts, so a command that resolved against a separate directory would be a
 * command acting on knowledge that does not exist.
 */
@FunctionalInterface
public interface ObserverDirectory {

    /**
     * The observer for one seated actor.
     *
     * @param actor the crew member
     * @param ship the ship they are crewing
     * @return their observer context, empty when they hold no knowledge
     */
    Optional<ObserverContext> observerFor(ActorKey actor, ShipKey ship);

    /**
     * The production binding: whoever the ledger has registered.
     *
     * @param ledger the authoritative knowledge ledger
     * @return a directory backed by it
     */
    static ObserverDirectory ofLedger(KnowledgeLedger ledger) {
        Objects.requireNonNull(ledger, "ledger");
        return (actor, ship) -> {
            for (ObserverKnowledge knowledge : ledger.all()) {
                ObserverContext context = knowledge.context();
                if (context.actor().equals(actor) && context.ship().equals(ship)) {
                    return Optional.of(context);
                }
            }
            return Optional.empty();
        };
    }
}
