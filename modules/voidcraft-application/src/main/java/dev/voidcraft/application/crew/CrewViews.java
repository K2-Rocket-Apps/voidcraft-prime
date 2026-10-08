package dev.voidcraft.application.crew;

import dev.voidcraft.application.sensor.ContactDisclosure;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.domain.crew.CrewViewPort;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewContact;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What one crew actor is allowed to know (ADR-0112 D7).
 *
 * <p>Two reads, both ones a player at the same seat already has. The ship's consoles of the roles the actor
 * holds, which a crew member aboard could walk up to. And the contacts the actor's own open seats were told,
 * each passed through {@link ContactDisclosure} — the same projector that decides what reaches a player's
 * screen — and then narrowed further to {@link CrewContact}, which names no ship and carries no
 * electronic-warfare flag. An actor with no seat open knows of no contacts. A ship that is not active is offered
 * as an empty, unloaded view: nothing about it is current.
 *
 * <p>{@link ContactRecord} never leaves this class: it holds the raw target and the server-only spoof flag, and
 * the crew framework's types cannot carry either.
 *
 * <p><b>Cost.</b> One station list read, one session list read, and at most {@link CrewView#MAX_CONTACTS}
 * disclosures per planned actor; the scheduler plans a bounded number of actors per tick.
 */
@CalledOn(ThreadRole.GAME)
public final class CrewViews implements CrewViewPort {

    private final StationGateway gateway;
    private final ShipDirectory directory;
    private final KnowledgeLedger knowledge;
    private final ContactDisclosure disclosure;

    /**
     * @param gateway the station gateway, for the ship's consoles and the actor's seats
     * @param directory each ship's lifecycle state
     * @param knowledge every seat's contacts
     * @param disclosure what a seat may be told about one
     */
    public CrewViews(StationGateway gateway, ShipDirectory directory, KnowledgeLedger knowledge,
            ContactDisclosure disclosure) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.disclosure = Objects.requireNonNull(disclosure, "disclosure");
    }

    @Override
    public CrewView viewOf(CrewActor actor, TickStamp tick) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(tick, "tick");
        var state = directory.stateOf(actor.ship());
        if (!state.isAvailable() || state.orElseThrow() != ShipLifecycleState.ACTIVE) {
            return CrewView.unloaded(actor.actor(), actor.ship(), tick.tick());
        }
        List<StationDescriptor> stations = new ArrayList<>();
        for (StationDescriptor station : gateway.stationsOf(actor.ship())) {
            if (actor.holds(station.role())) {
                stations.add(station);
            }
        }
        List<CrewContact> contacts = new ArrayList<>();
        for (SessionKey seat : gateway.sessionsOf(actor.actor())) {
            Optional<ObserverKnowledge> told = knowledge.knowledgeOf(new ObserverId(seat.session()));
            if (told.isEmpty() || !told.orElseThrow().context().ship().equals(actor.ship())) {
                continue;
            }
            for (ContactRecord record : told.orElseThrow().contacts()) {
                if (contacts.size() >= CrewView.MAX_CONTACTS) {
                    break;
                }
                disclosure.disclose(record, told.orElseThrow().context(), tick).map(CrewViews::narrowed)
                        .ifPresent(contacts::add);
            }
        }
        return new CrewView(actor.actor(), actor.ship(), true, stations, contacts, tick.tick());
    }

    private static CrewContact narrowed(ContactProjection told) {
        return new CrewContact(told.token().value(), told.state(), told.tier(), told.confidence().permille(),
                told.ageTicks(), told.fields().size());
    }
}
