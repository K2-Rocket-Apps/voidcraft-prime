package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeDelta;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.sensor.ContactCause;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContactProjectorTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;
    private final ContactProjector projector = new ContactProjector(POLICY);

    private static KnowledgeLedger ledger() {
        return new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
    }

    @Test
    @DisplayName("a basic contact discloses five detection fields and nothing else, at any role")
    void basicTier() {
        for (ObserverContext observer : new ObserverContext[] {
                KnowledgeFixtures.science(1L), KnowledgeFixtures.tactical(2L),
                KnowledgeFixtures.helm(3L)}) {
            KnowledgeLedger ledger = ledger();
            ObserverKnowledge knowledge = ledger.register(observer);
            ledger.observe(observer.id(),
                    KnowledgeFixtures.observation(observer, ScanTier.BASIC, 1));
            ContactProjection contact =
                    projector.project(knowledge, new TickStamp(1)).contacts().get(0);
            assertEquals(5, contact.fields().size(), observer.role() + " at BASIC");
            assertTrue(contact.carries(KnowledgeField.PRESENCE));
            assertFalse(contact.carries(KnowledgeField.ESTIMATED_POSITION));
            assertFalse(contact.carries(KnowledgeField.SHIELD_FREQUENCY_EXACT));
        }
    }

    @Test
    @DisplayName(
            "a deep scan discloses Science's intelligence to Science and Tactical, gunnery to Tactical, none to Helm")
    void deepTierByRole() {
        ObserverContext science = KnowledgeFixtures.science(1L);
        ObserverContext tactical = KnowledgeFixtures.tactical(2L);
        ObserverContext helm = KnowledgeFixtures.helm(3L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge scienceKnowledge = ledger.register(science);
        ObserverKnowledge tacticalKnowledge = ledger.register(tactical);
        ObserverKnowledge helmKnowledge = ledger.register(helm);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 1));
        ledger.observe(tactical.id(), KnowledgeFixtures.observation(tactical, ScanTier.DEEP, 1));
        ledger.observe(helm.id(), KnowledgeFixtures.observation(helm, ScanTier.DEEP, 1));

        ContactProjection scienceContact =
                projector.project(scienceKnowledge, new TickStamp(1)).contacts().get(0);
        ContactProjection tacticalContact =
                projector.project(tacticalKnowledge, new TickStamp(1)).contacts().get(0);
        ContactProjection helmContact =
                projector.project(helmKnowledge, new TickStamp(1)).contacts().get(0);

        assertTrue(scienceContact.carries(KnowledgeField.SHIELD_FREQUENCY_EXACT));
        assertTrue(scienceContact.carries(KnowledgeField.CARGO_MANIFEST));
        assertFalse(scienceContact.carries(KnowledgeField.STRUCTURAL_WEAKNESS));

        assertTrue(tacticalContact.carries(KnowledgeField.STRUCTURAL_WEAKNESS));
        assertTrue(tacticalContact.carries(KnowledgeField.WEAPON_MOUNT_CELLS));
        // ADR-0191 (plan 3.9, R1): Tactical is told everything Science is.
        assertTrue(tacticalContact.carries(KnowledgeField.SHIELD_FREQUENCY_EXACT));
        assertTrue(tacticalContact.carries(KnowledgeField.CREW_COUNT));

        assertFalse(helmContact.carries(KnowledgeField.SHIELD_FREQUENCY_EXACT));
        assertFalse(helmContact.carries(KnowledgeField.STRUCTURAL_WEAKNESS));
        assertTrue(helmContact.carries(KnowledgeField.ESTIMATED_POSITION),
                "a pilot still gets a plot");
    }

    @Test
    @DisplayName("a shed tier drops the values it earned rather than relabelling them")
    void decayDropsDeeperValues() {
        ObserverContext science = KnowledgeFixtures.science(1L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 0));
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 1));
        assertTrue(projector.project(knowledge, new TickStamp(1)).contacts().get(0)
                .carries(KnowledgeField.SHIELD_FREQUENCY_EXACT));

        long shed = 1L + POLICY.tierDropTicks();
        ledger.tick(new TickStamp(shed));
        ContactProjection after = projector.project(knowledge, new TickStamp(shed))
                .contacts().get(0);
        assertEquals(ScanTier.BETTER, after.tier());
        assertFalse(after.carries(KnowledgeField.SHIELD_FREQUENCY_EXACT));
        assertFalse(after.carries(KnowledgeField.CARGO_MANIFEST));
        assertTrue(after.carries(KnowledgeField.PRESENCE));
    }

    @Test
    @DisplayName("a further shed drops the banded values a coarse tier cannot honestly carry")
    void decayDropsFinerBands() {
        ObserverContext science = KnowledgeFixtures.science(1L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.BETTER, 0));
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.BETTER, 1));

        long shed = 1L + POLICY.tierDropTicks();
        ledger.tick(new TickStamp(shed));
        ContactProjection after = projector.project(knowledge, new TickStamp(shed))
                .contacts().get(0);
        assertEquals(ScanTier.BASIC, after.tier());
        assertTrue(after.carries(KnowledgeField.PRESENCE), "existence survives any tier");
        assertTrue(after.carries(KnowledgeField.MOTION_STATE), "a coarse field survives");
        assertFalse(after.carries(KnowledgeField.BEARING),
                "a sixteen-band bearing is not a four-band bearing");
        assertFalse(after.carries(KnowledgeField.ESTIMATED_POSITION));
    }

    @Test
    @DisplayName("a lost contact is still disclosed, and is marked lost rather than plotted")
    void lostContactsAreDisclosed() {
        ObserverContext science = KnowledgeFixtures.science(1L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.BETTER, 0));
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.BETTER, 1));
        long lost = 1L + POLICY.loseAfterTicks();
        ledger.tick(new TickStamp(lost));

        ContactProjection contact =
                projector.project(knowledge, new TickStamp(lost)).contacts().get(0);
        assertEquals(ContactState.LOST, contact.state());
        assertFalse(contact.state().plotted());
        assertEquals(ScanTier.NONE, contact.tier(),
                "by the time decay loses a track it has already shed every tier");
        assertTrue(contact.fields().isEmpty(),
                "a contact with no surviving depth carries no field at all");
    }

    @Test
    @DisplayName("a dropped contact is projected to nothing")
    void droppedContactsVanish() {
        ObserverContext science = KnowledgeFixtures.science(1L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.BETTER, 1));
        knowledge.apply(KnowledgeFixtures.TARGET, ContactCause.PERMISSION_CHANGE, new TickStamp(2));
        assertTrue(projector.project(knowledge, new TickStamp(2)).contacts().isEmpty());
    }

    @Test
    @DisplayName("confidence falls with age in the projection, without a stored write per tick")
    void confidenceIsDerived() {
        ObserverContext science = KnowledgeFixtures.science(1L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.BETTER, 0));
        assertEquals(1000, projector.project(knowledge, new TickStamp(0))
                .contacts().get(0).confidence().permille());
        assertEquals(920, projector.project(knowledge, new TickStamp(10))
                .contacts().get(0).confidence().permille());
        assertEquals(10, projector.project(knowledge, new TickStamp(10))
                .contacts().get(0).ageTicks());
    }

    @Test
    @DisplayName("a delta names what changed and what to forget, and is empty when nothing did")
    void deltas() {
        ObserverContext science = KnowledgeFixtures.science(1L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge knowledge = ledger.register(science);
        KnowledgeProjection acknowledged = KnowledgeProjection.empty();

        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.BASIC, 1));
        KnowledgeDelta first =
                projector.delta(knowledge, acknowledged, new TickStamp(1)).orElseThrow();
        assertEquals(1, first.changed().size());
        assertTrue(first.removed().isEmpty());

        KnowledgeProjection current = projector.project(knowledge, new TickStamp(1));
        assertTrue(projector.delta(knowledge, current, new TickStamp(1)).isEmpty());

        knowledge.apply(KnowledgeFixtures.TARGET, ContactCause.EVICTED, new TickStamp(2));
        KnowledgeDelta removal =
                projector.delta(knowledge, current, new TickStamp(2)).orElseThrow();
        assertTrue(removal.changed().isEmpty());
        assertEquals(1, removal.removed().size());
    }

    @Test
    @DisplayName("the projection carries the grants it was built under")
    void grantsTravelWithTheProjection() {
        ObserverContext tactical = KnowledgeFixtures.tactical(1L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge knowledge = ledger.register(tactical);
        ledger.observe(tactical.id(), KnowledgeFixtures.observation(tactical, ScanTier.DEEP, 1));
        ContactProjection contact =
                projector.project(knowledge, new TickStamp(1)).contacts().get(0);
        assertEquals(tactical.grants(), contact.grants());
    }

    @Test
    @DisplayName("an unprojectable record discloses nothing, not an empty contact")
    void unprojectableRecordsAreAbsent() {
        ObserverContext science = KnowledgeFixtures.science(1L);
        KnowledgeLedger ledger = ledger();
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.BASIC, 1));
        ContactRecord record = knowledge.of(KnowledgeFixtures.TARGET).orElseThrow();
        Optional<ContactProjection> projected = projector.projectContact(
                record.inState(ContactState.DROPPED), science, new TickStamp(1));
        assertTrue(projected.isEmpty());
    }
}
