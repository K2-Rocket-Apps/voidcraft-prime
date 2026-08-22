package dev.voidcraft.application.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ContactQuery;
import dev.voidcraft.contract.sensor.ContactQueryResponse;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObservationGeometry;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.KnowledgeRefusal;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SensorQueryGateTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;
    private static final ShipKey TARGET = new ShipKey(4242L);
    private static final ShipKey OWN_SHIP = new ShipKey(11L);

    /**
     * A disclosure that counts its calls, so the test can assert that a refused query never
     * reached authoritative state at all.
     */
    private static final class CountingDisclosure implements ContactDisclosure {

        private final List<ContactRecord> seen = new ArrayList<>();

        @Override
        public Optional<ContactProjection> disclose(
                ContactRecord record, ObserverContext context, TickStamp now) {
            seen.add(record);
            List<DisclosedField> fields = new ArrayList<>();
            for (var believed : record.believed()) {
                if (context.grants().containsAll(requiredDomains(believed.field()))) {
                    fields.add(new DisclosedField(believed.field(), believed.value()));
                }
            }
            return Optional.of(new ContactProjection(record.token(), record.state(), record.tier(),
                    record.confidence(), record.ageTicks(now), record.provenance(),
                    context.grants(), fields));
        }

        private static Set<CommandDomain> requiredDomains(KnowledgeField field) {
            return dev.voidcraft.model.sensor.DisclosureMatrix.INSTANCE.row(field)
                    .requiredDomain().map(Set::of).orElse(Set.of());
        }
    }

    private static ObserverContext observer(long id, ShipKey ship, StationRole role) {
        return ObserverContext.seated(new ObserverId(id), new ActorKey(id), ship, role, 0L,
                StationPermissions.standard(), SharePolicy.CREW);
    }

    private static Observation observation(ObserverContext observer, ScanTier tier, long tick) {
        ShipTruth truth = ShipTruth.of(TARGET, new WorldPoint(100.0, 20.0, -50.0),
                        new WorldVector(1.0, 0.0, 0.0), 40.0)
                .scalar(KnowledgeField.SHIELD_PRESENCE, 1L, 1L)
                .scalar(KnowledgeField.SHIELD_FREQUENCY_EXACT, 937L, 1024L)
                .build();
        ContactEstimate estimate = new ContactEstimate(new WorldPoint(100.0, 20.0, -50.0),
                new WorldVector(1.0, 0.0, 0.0), 2.0, 0.25, 40.0);
        return Observation.genuine(TARGET, tier, Confidence.FULL, estimate,
                Provenance.OWN_SENSORS,
                TruthReduction.reduce(truth, estimate,
                        new ObservationGeometry(120.0, 30.0, true), tier, observer.grants()),
                new TickStamp(tick));
    }

    @Test
    @DisplayName("a query for a held contact is answered with the observer's whole projection")
    void admittedQuery() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), observation(science, ScanTier.DEEP, 1));
        ContactToken token = knowledge.of(TARGET).orElseThrow().token();

        SensorQueryGate gate =
                new SensorQueryGate(ledger, new CountingDisclosure(), 4, 8);
        ContactQueryResponse response = gate.query(science.id(),
                new ContactQuery(token, Set.of(KnowledgeField.SHIELD_FREQUENCY_EXACT), 0L),
                new TickStamp(1));
        assertTrue(response.contact().isPresent());
        assertTrue(response.contact().get().carries(KnowledgeField.SHIELD_FREQUENCY_EXACT));
    }

    @Test
    @DisplayName("another observer's token is refused exactly as an unknown one is")
    void tokenGuessingLearnsNothing() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext holder = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        ObserverContext other = observer(2L, new ShipKey(77L), StationRoles.SCIENCE);
        ObserverKnowledge knowledge = ledger.register(holder);
        ledger.register(other);
        ledger.observe(holder.id(), observation(holder, ScanTier.BETTER, 1));
        ContactToken token = knowledge.of(TARGET).orElseThrow().token();

        SensorQueryGate gate = new SensorQueryGate(ledger, new CountingDisclosure(), 4, 8);
        ContactQueryResponse borrowed = gate.query(other.id(),
                new ContactQuery(token, Set.of(KnowledgeField.PRESENCE), 0L), new TickStamp(1));
        ContactQueryResponse invented = gate.query(other.id(),
                new ContactQuery(new ContactToken(987_654L), Set.of(KnowledgeField.PRESENCE), 0L),
                new TickStamp(1));
        assertEquals(KnowledgeRefusal.CONTACT_UNAVAILABLE, borrowed.refusal().orElseThrow());
        assertEquals(borrowed.refusal(), invented.refusal());
    }

    @Test
    @DisplayName("a rate-limited query never reaches authoritative state")
    void rateLimitPrecedesLookup() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), observation(science, ScanTier.BETTER, 1));
        ContactToken token = knowledge.of(TARGET).orElseThrow().token();

        CountingDisclosure disclosure = new CountingDisclosure();
        SensorQueryGate gate = new SensorQueryGate(ledger, disclosure, 2, 8);
        ContactQuery query = new ContactQuery(token, Set.of(KnowledgeField.PRESENCE), 0L);
        assertTrue(gate.query(science.id(), query, new TickStamp(1)).contact().isPresent());
        assertTrue(gate.query(science.id(), query, new TickStamp(1)).contact().isPresent());
        assertEquals(KnowledgeRefusal.RATE_LIMITED,
                gate.query(science.id(), query, new TickStamp(1)).refusal().orElseThrow());
        assertEquals(2, disclosure.seen.size(), "the refused query read nothing");

        // The window is per tick, so the next tick admits again.
        assertTrue(gate.query(science.id(), query, new TickStamp(2)).contact().isPresent());
    }

    @Test
    @DisplayName("the rate window is bounded, and it is checked before any state is read")
    void rateStateIsBounded() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        for (long id = 1L; id <= 4L; id++) {
            ledger.register(observer(id, OWN_SHIP, StationRoles.SCIENCE));
        }
        SensorQueryGate gate = new SensorQueryGate(ledger, new CountingDisclosure(), 4, 2);
        ContactQuery query =
                new ContactQuery(new ContactToken(1L), Set.of(KnowledgeField.PRESENCE), 0L);
        gate.query(new ObserverId(1L), query, new TickStamp(1));
        gate.query(new ObserverId(2L), query, new TickStamp(1));
        assertEquals(2, gate.trackedObservers());
        assertEquals(KnowledgeRefusal.RATE_LIMITED,
                gate.query(new ObserverId(3L), query, new TickStamp(1)).refusal().orElseThrow());
        assertEquals(2, gate.trackedObservers(), "the map is bounded, not grown to fit");

        gate.release(new ObserverId(1L));
        assertEquals(1, gate.trackedObservers());
    }

    @Test
    @DisplayName("an observer the ledger does not know is refused without disclosing anything else")
    void unknownObserverRefused() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ledger.register(observer(1L, OWN_SHIP, StationRoles.SCIENCE));
        CountingDisclosure disclosure = new CountingDisclosure();
        SensorQueryGate gate = new SensorQueryGate(ledger, disclosure, 4, 8);
        ContactQuery query =
                new ContactQuery(new ContactToken(1L), Set.of(KnowledgeField.PRESENCE), 0L);
        assertEquals(KnowledgeRefusal.NO_SUCH_OBSERVER,
                gate.query(new ObserverId(99L), query, new TickStamp(1)).refusal().orElseThrow());
        assertTrue(disclosure.seen.isEmpty(), "no contact was read to answer that");
    }

    @Test
    @DisplayName("a query claiming a version the observer has not reached is refused as stale")
    void staleVersionRefused() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), observation(science, ScanTier.BETTER, 1));
        ContactToken token = knowledge.of(TARGET).orElseThrow().token();

        SensorQueryGate gate = new SensorQueryGate(ledger, new CountingDisclosure(), 4, 8);
        assertEquals(KnowledgeRefusal.STALE_VERSION, gate.query(science.id(),
                new ContactQuery(token, Set.of(KnowledgeField.PRESENCE), 9_999L),
                new TickStamp(1)).refusal().orElseThrow());
    }

    @Test
    @DisplayName("a query for nothing the observer has earned says so without naming the target")
    void notDisclosed() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), observation(science, ScanTier.BASIC, 1));
        ContactToken token = knowledge.of(TARGET).orElseThrow().token();

        SensorQueryGate gate = new SensorQueryGate(ledger, new CountingDisclosure(), 4, 8);
        ContactQueryResponse response = gate.query(science.id(),
                new ContactQuery(token, Set.of(KnowledgeField.SHIELD_FREQUENCY_EXACT), 0L),
                new TickStamp(1));
        assertEquals(KnowledgeRefusal.NOT_DISCLOSED, response.refusal().orElseThrow());
    }

    @Test
    @DisplayName("a malformed query cannot be built, so it never reaches the gate")
    void malformedQueriesAreRefusedAtConstruction() {
        assertThrows(IllegalArgumentException.class,
                () -> new ContactQuery(new ContactToken(1L), Set.of(), 0L));
        assertThrows(IllegalArgumentException.class, () -> new ContactQuery(
                new ContactToken(1L), Set.of(KnowledgeField.PRESENCE), -1L));
        assertThrows(IllegalArgumentException.class,
                () -> new ContactQuery(new ContactToken(0L), Set.of(KnowledgeField.PRESENCE), 0L));

        Set<KnowledgeField> tooMany = java.util.EnumSet.noneOf(KnowledgeField.class);
        int index = 0;
        for (KnowledgeField field : KnowledgeField.values()) {
            if (index++ > ContactQuery.MAXIMUM_REQUESTED_FIELDS) {
                break;
            }
            tooMany.add(field);
        }
        assertThrows(IllegalArgumentException.class,
                () -> new ContactQuery(new ContactToken(1L), tooMany, 0L));
    }
}
