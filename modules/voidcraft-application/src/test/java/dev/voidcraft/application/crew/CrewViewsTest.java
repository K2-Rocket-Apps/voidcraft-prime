package dev.voidcraft.application.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.sensor.ContactDisclosure;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObservationGeometry;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewContact;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0112 D7: an actor knows only what a player at its own seat is told, narrowed further; nothing of a ship
 * that is not loaded; and nothing at all of contacts before it holds a seat.
 */
class CrewViewsTest {

    private static final ShipKey ENEMY = new ShipKey(4242L);
    private static final ActorKey CREW = new ActorKey(4_700_000_000_000_000_001L);
    private static final ActorKey OTHER = new ActorKey(4_700_000_000_000_000_002L);

    /** Discloses everything the record holds and counts what it was asked to disclose. */
    private static final class OpenDisclosure implements ContactDisclosure {
        final List<ContactRecord> asked = new ArrayList<>();
        boolean refuse;

        @Override
        public Optional<ContactProjection> disclose(ContactRecord record, ObserverContext context, TickStamp now) {
            asked.add(record);
            if (refuse) {
                return Optional.empty();
            }
            List<DisclosedField> fields = record.believed().stream()
                    .map(believed -> new DisclosedField(believed.field(), believed.value())).toList();
            return Optional.of(new ContactProjection(record.token(), record.state(), record.tier(),
                    record.confidence(), record.ageTicks(now), record.provenance(), context.grants(), fields));
        }
    }

    private static Observation sighting(ObserverContext observer, long tick, boolean spoofed) {
        ShipTruth truth = ShipTruth.of(ENEMY, new WorldPoint(100.0, 20.0, -50.0), new WorldVector(1.0, 0.0, 0.0), 40.0)
                .scalar(KnowledgeField.SHIELD_PRESENCE, 1L, 1L).build();
        ContactEstimate estimate = new ContactEstimate(new WorldPoint(100.0, 20.0, -50.0),
                new WorldVector(1.0, 0.0, 0.0), 2.0, 0.25, 40.0);
        Observation genuine = Observation.genuine(ENEMY, ScanTier.DEEP, Confidence.FULL, estimate,
                Provenance.OWN_SENSORS, TruthReduction.reduce(truth, estimate,
                        new ObservationGeometry(120.0, 30.0, true), ScanTier.DEEP, observer.grants()),
                new TickStamp(tick));
        return spoofed ? new Observation(genuine.target(), genuine.tier(), genuine.confidence(), genuine.estimate(),
                genuine.provenance(), genuine.believed(), genuine.at(), true) : genuine;
    }

    private static CrewActor actor(ActorKey key, ShipKey ship) {
        return new CrewActor(key, ship, Set.of(StationRoles.TACTICAL), Set.of(), CrewActorState.ACTIVE, 1L, 0L);
    }

    @Test
    @DisplayName("contacts come only from the actor's own seat, through disclosure, and carry no ship or spoof flag")
    void contactsComeOnlyFromItsOwnSeat() {
        CrewStationRig rig = new CrewStationRig();
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        OpenDisclosure disclosure = new OpenDisclosure();
        CrewViews views = new CrewViews(rig.gateway, rig.world.directory(), ledger, disclosure);
        CrewActor crew = actor(CREW, rig.ship);

        CrewView seatless = views.viewOf(crew, rig.now());
        assertTrue(seatless.loaded());
        assertTrue(seatless.contacts().isEmpty(), "no seat, no contacts");
        assertTrue(disclosure.asked.isEmpty(), "and nothing authoritative was even read for it");
        assertEquals(List.of(rig.tactical), seatless.stations(), "only the consoles of the roles it holds");

        // Another actor's seat holds a contact; this actor still knows nothing of it.
        rig.actions.dispatch(rig.attempt(OTHER, CrewStationRig.throttle(rig.tactical, 100)), rig.now());
        SessionKey otherSeat = rig.gateway.sessionsOf(OTHER).get(0);
        ObserverContext otherObserver = ObserverContext.seated(new ObserverId(otherSeat.session()), OTHER, rig.ship,
                StationRoles.TACTICAL, 0L, StationPermissions.standard(), SharePolicy.CREW);
        ledger.register(otherObserver);
        ledger.observe(otherObserver.id(), sighting(otherObserver, rig.now().tick(), false));
        assertTrue(views.viewOf(crew, rig.now()).contacts().isEmpty(), "another seat's picture is not this actor's");

        rig.actions.dispatch(rig.attempt(CREW, CrewStationRig.throttle(rig.helm, 100)), rig.now());
        SessionKey seat = rig.gateway.sessionsOf(CREW).get(0);
        ObserverContext observer = ObserverContext.seated(new ObserverId(seat.session()), CREW, rig.ship,
                StationRoles.HELM, 0L, StationPermissions.standard(), SharePolicy.CREW);
        ledger.register(observer);
        ledger.observe(observer.id(), sighting(observer, rig.now().tick(), true));

        CrewView seated = views.viewOf(crew, rig.now());
        assertEquals(1, seated.contacts().size(), "its own seat's contact, as disclosed");
        CrewContact contact = seated.contacts().get(0);
        assertEquals(ScanTier.DEEP, contact.tier());
        assertTrue(contact.fields() > 0);
        List<String> components = Arrays.stream(CrewContact.class.getRecordComponents())
                .map(RecordComponent::getName).sorted().toList();
        assertEquals(List.of("ageTicks", "confidencePermille", "fields", "state", "tier", "token"), components,
                "no ship key, no position, no spoof flag: the type cannot carry them");
        assertEquals(1, disclosure.asked.stream().filter(record -> record.spoofed()).count(),
                "the spoofed return reached disclosure, the only place allowed to judge it");

        disclosure.refuse = true;
        assertTrue(views.viewOf(crew, rig.now()).contacts().isEmpty(), "what disclosure refuses, crew never see");
    }

    @Test
    @DisplayName("an actor aboard a ship that is not loaded is offered nothing of her")
    void unloaded() {
        CrewStationRig rig = new CrewStationRig();
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        OpenDisclosure disclosure = new OpenDisclosure();
        CrewViews views = new CrewViews(rig.gateway, rig.world.directory(), ledger, disclosure);
        rig.world.suspend(rig.ship);
        CrewView view = views.viewOf(actor(CREW, rig.ship), rig.now());
        assertFalse(view.loaded());
        assertTrue(view.stations().isEmpty());
        assertTrue(view.contacts().isEmpty());
        assertTrue(disclosure.asked.isEmpty());

        CrewView unknown = views.viewOf(actor(CREW, new ShipKey(999_999L)), rig.now());
        assertFalse(unknown.loaded(), "a ship the directory does not know is not loaded either");
    }
}
