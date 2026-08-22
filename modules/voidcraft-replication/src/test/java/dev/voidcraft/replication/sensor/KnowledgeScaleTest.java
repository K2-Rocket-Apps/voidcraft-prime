package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactPayloadCodec;
import dev.voidcraft.contract.sensor.KnowledgeDelta;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The scale model: contacts times observers times fields, measured rather than asserted.
 *
 * <p>ADR-0003's sensor-knowledge share is 5% of a per-observer budget. These tests fill an
 * observer's set to its declared cap, encode the real payload, and compare the measured bytes with
 * the budget the tier claims — so "the budget is feasible" is a number this build produced, not a
 * number the specification asserted about itself.
 */
class KnowledgeScaleTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;
    private final ContactPayloadCodec codec = new ContactPayloadCodec();
    private final ContactProjector projector = new ContactProjector(POLICY);

    private ObserverKnowledge fill(KnowledgeBudget budget, ObserverContext observer) {
        KnowledgeLedger ledger = new KnowledgeLedger(budget, POLICY);
        ObserverKnowledge knowledge = ledger.register(observer);
        for (int index = 0; index < budget.maximumContacts(); index++) {
            ScanTier tier = index < budget.maximumDeepContacts() ? ScanTier.DEEP : ScanTier.BETTER;
            ledger.observe(observer.id(), KnowledgeFixtures.observation(
                    observer, new ShipKey(100_000L + index), tier, 1));
        }
        return knowledge;
    }

    @Test
    @DisplayName("a saturated observer's whole snapshot stays inside its tier's refresh allowance")
    void snapshotFitsTheBudget() {
        for (KnowledgeBudget budget : KnowledgeBudget.approved()) {
            ObserverContext observer = KnowledgeFixtures.science(1L);
            ObserverKnowledge knowledge = fill(budget, observer);
            assertEquals(budget.maximumContacts(), knowledge.size());
            assertEquals(budget.maximumDeepContacts(), knowledge.deepContacts());

            byte[] snapshot = codec.encode(projector.project(knowledge, new TickStamp(1)));
            long allowance = (long) budget.bytesPerSecond() * budget.refreshWindowSeconds();
            assertTrue(snapshot.length <= allowance,
                    budget.tierId() + " snapshot is " + snapshot.length + " B against a "
                            + allowance + " B refresh allowance");
            assertTrue(snapshot.length <= budget.fullCycleBytes(),
                    budget.tierId() + " snapshot is " + snapshot.length
                            + " B against a declared worst case of " + budget.fullCycleBytes()
                            + " B");
        }
    }

    @Test
    @DisplayName("the deepest observer's field population is bounded, not open-ended")
    void fieldPopulationIsBounded() {
        ObserverContext observer = KnowledgeFixtures.science(1L);
        ObserverKnowledge knowledge = fill(KnowledgeBudget.FLEET, observer);
        KnowledgeProjection projection = projector.project(knowledge, new TickStamp(1));
        long fields = projection.contacts().stream().mapToLong(contact -> contact.fields().size())
                .sum();
        assertTrue(fields <= ContactPayloadCodec.MAXIMUM_FIELD_ENTRIES
                        * (long) KnowledgeBudget.FLEET.maximumContacts(),
                "a saturated fleet observer holds " + fields + " field entries");
        for (var contact : projection.contacts()) {
            assertTrue(contact.fields().size() <= ContactPayloadCodec.MAXIMUM_FIELD_ENTRIES,
                    "one contact holds " + contact.fields().size() + " field entries");
        }
        assertTrue(projection.contacts().size() <= ContactPayloadCodec.MAXIMUM_CONTACTS);
    }

    @Test
    @DisplayName("a whole fleet tier's sensor egress is a bounded number of bytes per second")
    void tierEgressIsBounded() {
        KnowledgeBudget budget = KnowledgeBudget.FLEET;
        ObserverContext observer = KnowledgeFixtures.science(1L);
        byte[] snapshot = codec.encode(
                projector.project(fill(budget, observer), new TickStamp(1)));
        long perObserverPerSecond = snapshot.length / budget.refreshWindowSeconds();
        long tierPerSecond = perObserverPerSecond * budget.observers();
        assertTrue(tierPerSecond <= budget.tierBytesPerSecond(),
                "measured " + tierPerSecond + " B/s against a budgeted "
                        + budget.tierBytesPerSecond() + " B/s");
    }

    @Test
    @DisplayName("a steady tick sends a delta, not a snapshot")
    void deltasAreSmallerThanSnapshots() {
        KnowledgeBudget budget = KnowledgeBudget.CAPITAL;
        ObserverContext observer = KnowledgeFixtures.science(1L);
        KnowledgeLedger ledger = new KnowledgeLedger(budget, POLICY);
        ObserverKnowledge knowledge = ledger.register(observer);
        for (int index = 0; index < 32; index++) {
            ledger.observe(observer.id(), KnowledgeFixtures.observation(
                    observer, new ShipKey(200_000L + index), ScanTier.BETTER, 1));
        }
        KnowledgeProjection acknowledged = projector.project(knowledge, new TickStamp(1));
        byte[] snapshot = codec.encode(acknowledged);

        ledger.observe(observer.id(), KnowledgeFixtures.observation(
                observer, new ShipKey(200_000L), ScanTier.DEEP, 2));
        KnowledgeDelta delta =
                projector.delta(knowledge, acknowledged, new TickStamp(2)).orElseThrow();
        byte[] encoded = codec.encodeDelta(delta);
        assertEquals(1, delta.changed().size());
        assertTrue(encoded.length * 4 < snapshot.length,
                "a one-contact delta is " + encoded.length + " B against a " + snapshot.length
                        + " B snapshot");
    }

    @Test
    @DisplayName("ageing a saturated fleet observer touches only what is due")
    void ageingCostIsProportionalToChange() {
        KnowledgeBudget budget = KnowledgeBudget.FLEET;
        ObserverContext observer = KnowledgeFixtures.observer(1L, StationRoles.SCIENCE);
        KnowledgeLedger ledger = new KnowledgeLedger(budget, POLICY);
        ledger.register(observer);
        for (int index = 0; index < budget.maximumContacts(); index++) {
            ledger.observe(observer.id(), KnowledgeFixtures.observation(
                    observer, new ShipKey(300_000L + index), ScanTier.BETTER, 1));
        }
        assertEquals(0, ledger.tick(new TickStamp(POLICY.degradeAfterTicks())),
                "nothing is due one tick before the first deadline");
        assertEquals(budget.maximumContacts(),
                ledger.tick(new TickStamp(1L + POLICY.degradeAfterTicks())),
                "the whole set was observed on one tick, so the whole set degrades on one tick");

        // One contact is refreshed. Its next deadline is its own; the rest now sit on the much
        // later stale threshold, so the following ticks touch one contact rather than all of them.
        long refresh = 2L + POLICY.degradeAfterTicks();
        ledger.observe(observer.id(), KnowledgeFixtures.observation(
                observer, new ShipKey(300_000L), ScanTier.BETTER, refresh));
        assertEquals(0, ledger.tick(new TickStamp(refresh + POLICY.degradeAfterTicks() - 1)));
        assertEquals(1, ledger.tick(new TickStamp(refresh + POLICY.degradeAfterTicks())),
                "only the refreshed contact's deadline has come round again");
    }
}
