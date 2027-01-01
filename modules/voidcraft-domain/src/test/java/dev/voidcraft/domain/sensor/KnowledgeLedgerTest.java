package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactCause;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeRefusal;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KnowledgeLedgerTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;

    private static KnowledgeLedger ledger() {
        return new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
    }

    private static Observation observation(ShipKey target, ScanTier tier, long tick) {
        return Observation.genuine(
                target,
                tier,
                Confidence.FULL,
                SensorFixtures.estimate(),
                Provenance.OWN_SENSORS,
                TruthReduction.reduce(SensorFixtures.truth(), SensorFixtures.estimate(),
                        SensorFixtures.geometry(), tier,
                        SensorFixtures.science(1L).grants()),
                new TickStamp(tick));
    }

    @Test
    @DisplayName("a first return acquires, and a second one turns the acquisition into a track")
    void acquisitionAndRefresh() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ledger.register(observer);

        KnowledgeOutcome first =
                ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 5));
        assertTrue(first.accepted());
        assertEquals(ContactState.ACQUIRING, first.state().orElseThrow());
        assertEquals(ContactCause.DETECTION, first.cause().orElseThrow());

        KnowledgeOutcome second =
                ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 6));
        assertEquals(ContactState.TRACKED, second.state().orElseThrow());
        assertEquals(ContactCause.REFRESH, second.cause().orElseThrow());
    }

    @Test
    @DisplayName("an unregistered observer's return is refused before anything is stored")
    void unregisteredObserverRefused() {
        KnowledgeLedger ledger = ledger();
        KnowledgeOutcome outcome = ledger.observe(
                new ObserverId(99L), observation(SensorFixtures.TARGET, ScanTier.BASIC, 1));
        assertFalse(outcome.accepted());
        assertEquals(KnowledgeRefusal.NO_SUCH_OBSERVER, outcome.refusal().orElseThrow());
        assertTrue(ledger.all().isEmpty());
    }

    @Test
    @DisplayName("depth is earned by observation and shed by time, one tier at a time")
    void tierProgressionAndDecay() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);

        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 0));
        assertEquals(ScanTier.BASIC, knowledge.of(SensorFixtures.TARGET).orElseThrow().tier());
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BETTER, 1));
        assertEquals(ScanTier.BETTER, knowledge.of(SensorFixtures.TARGET).orElseThrow().tier());
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.DEEP, 2));
        assertEquals(ScanTier.DEEP, knowledge.of(SensorFixtures.TARGET).orElseThrow().tier());

        ledger.tick(new TickStamp(2 + POLICY.tierDropTicks()));
        ContactRecord shed = knowledge.of(SensorFixtures.TARGET).orElseThrow();
        assertEquals(ScanTier.BETTER, shed.tier());
        assertEquals(ScanTier.DEEP, shed.observedTier());
        assertTrue(shed.believed().stream().allMatch(field -> field.survivesAt(ScanTier.BETTER)),
                "values a shed tier no longer grants are dropped, not relabelled");
        assertTrue(shed.believed().stream().noneMatch(
                field -> field.field() == dev.voidcraft.model.sensor.KnowledgeField
                        .SHIELD_FREQUENCY_EXACT),
                "the exact frequency does not survive the first shed tier");
    }

    @Test
    @DisplayName("a track degrades, goes stale, is lost, and is finally forgotten")
    void decayToForgotten() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BETTER, 0));
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BETTER, 1));

        ledger.tick(new TickStamp(1 + POLICY.degradeAfterTicks()));
        assertEquals(ContactState.DEGRADED,
                knowledge.of(SensorFixtures.TARGET).orElseThrow().state());
        ledger.tick(new TickStamp(1 + POLICY.staleAfterTicks()));
        assertEquals(ContactState.STALE, knowledge.of(SensorFixtures.TARGET).orElseThrow().state());
        ledger.tick(new TickStamp(1 + POLICY.loseAfterTicks()));
        assertEquals(ContactState.LOST, knowledge.of(SensorFixtures.TARGET).orElseThrow().state());
        ledger.tick(new TickStamp(1 + POLICY.forgetAfterTicks()));
        assertTrue(knowledge.of(SensorFixtures.TARGET).isEmpty());
    }

    @Test
    @DisplayName("a lost contact is reacquired into acquiring, keeping its token")
    void reacquisitionKeepsTheToken() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.DEEP, 0));
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.DEEP, 1));
        var token = knowledge.of(SensorFixtures.TARGET).orElseThrow().token();

        ledger.tick(new TickStamp(1 + POLICY.loseAfterTicks()));
        assertEquals(ContactState.LOST, knowledge.of(SensorFixtures.TARGET).orElseThrow().state());

        long reacquireTick = 2 + POLICY.loseAfterTicks();
        KnowledgeOutcome outcome = ledger.observe(observer.id(),
                observation(SensorFixtures.TARGET, ScanTier.BASIC, reacquireTick));
        assertEquals(ContactCause.REACQUISITION, outcome.cause().orElseThrow());
        assertEquals(ContactState.ACQUIRING, outcome.state().orElseThrow());
        ContactRecord record = knowledge.of(SensorFixtures.TARGET).orElseThrow();
        assertEquals(token, record.token(), "reacquisition is cheaper than acquisition");
        assertEquals(ScanTier.BASIC, record.tier(), "depth has to be re-earned");
    }

    @Test
    @DisplayName("ageing touches only the contacts whose deadline arrived")
    void ageingIsIndexed() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        for (int index = 1; index <= 8; index++) {
            ledger.observe(observer.id(), observation(new ShipKey(1000L + index), ScanTier.BASIC,
                    index));
        }
        assertEquals(0, ledger.tick(new TickStamp(9)), "nothing is due yet");
        long firstDeadline = 1L + POLICY.degradeAfterTicks();
        assertEquals(1, ledger.tick(new TickStamp(firstDeadline)),
                "only the oldest contact is due");
        assertEquals(8, knowledge.size());
    }

    @Test
    @DisplayName("a full set evicts its least valuable contact rather than refusing the newest")
    void evictionOrder() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        int cap = KnowledgeBudget.PATROL.maximumContacts();
        for (int index = 0; index < cap; index++) {
            ledger.observe(observer.id(),
                    observation(new ShipKey(2000L + index), ScanTier.BASIC, 1));
        }
        assertTrue(knowledge.full());
        // Age the whole set past "lost" so every held contact is a memory, then acquire one more.
        ledger.tick(new TickStamp(1 + POLICY.loseAfterTicks()));
        KnowledgeOutcome outcome = ledger.observe(observer.id(),
                observation(new ShipKey(9999L), ScanTier.BETTER, 2 + POLICY.loseAfterTicks()));
        assertTrue(outcome.accepted(), "a fresh contact displaces a lost memory");
        assertEquals(cap, knowledge.size());
        assertTrue(knowledge.of(new ShipKey(9999L)).isPresent());
    }

    @Test
    @DisplayName("a full set of healthy tracks refuses a shallower new contact rather than churning")
    void evictionRefusesWhenNothingIsCheaper() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ledger.register(observer);
        int cap = KnowledgeBudget.PATROL.maximumContacts();
        for (int index = 0; index < cap; index++) {
            ledger.observe(observer.id(),
                    observation(new ShipKey(3000L + index), ScanTier.BETTER, 1));
        }
        KnowledgeOutcome outcome =
                ledger.observe(observer.id(), observation(new ShipKey(8888L), ScanTier.BASIC, 2));
        assertFalse(outcome.accepted());
        assertEquals(KnowledgeRefusal.CONTACT_BUDGET_FULL, outcome.refusal().orElseThrow());
    }

    @Test
    @DisplayName("deep contacts are capped separately, and an excess return lands one tier down")
    void deepContactsAreCapped() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        int deepCap = KnowledgeBudget.PATROL.maximumDeepContacts();
        for (int index = 0; index <= deepCap; index++) {
            ledger.observe(observer.id(), observation(new ShipKey(4000L + index), ScanTier.DEEP, 1));
        }
        assertEquals(deepCap, knowledge.deepContacts());
        assertEquals(ScanTier.BETTER,
                knowledge.of(new ShipKey(4000L + deepCap)).orElseThrow().tier());
    }

    @Test
    @DisplayName("crew sharing reaches the same hull only, and never re-shares what it received")
    void crewSharing() {
        KnowledgeLedger ledger = ledger();
        ObserverContext scanner = SensorFixtures.science(1L);
        ObserverContext crewmate = SensorFixtures.tactical(2L);
        ObserverContext stranger = SensorFixtures.observer(3L, new ShipKey(77L),
                StationRoles.SCIENCE, 0L);
        ledger.register(scanner);
        ObserverKnowledge crewKnowledge = ledger.register(crewmate);
        ObserverKnowledge strangerKnowledge = ledger.register(stranger);

        ledger.observe(scanner.id(), observation(SensorFixtures.TARGET, ScanTier.BETTER, 1));
        assertEquals(1, ledger.share(new TickStamp(1), 64));

        ContactRecord received = crewKnowledge.of(SensorFixtures.TARGET).orElseThrow();
        assertEquals(Provenance.CREW_SHARED, received.provenance());
        assertEquals(SharePolicy.PRIVATE, received.share(), "a received contact is not re-shared");
        assertTrue(strangerKnowledge.of(SensorFixtures.TARGET).isEmpty());

        assertEquals(0, ledger.share(new TickStamp(2), 64), "sharing converges");
    }

    @Test
    @DisplayName("a shared contact carries nothing the receiver's own role has not earned")
    void sharingDoesNotWidenDisclosure() {
        KnowledgeLedger ledger = ledger();
        ObserverContext scanner = SensorFixtures.science(1L);
        ObserverContext pilot = SensorFixtures.helm(2L);
        ObserverContext gunner = SensorFixtures.tactical(3L);
        ledger.register(scanner);
        ObserverKnowledge pilotKnowledge = ledger.register(pilot);
        ObserverKnowledge gunnerKnowledge = ledger.register(gunner);
        ledger.observe(scanner.id(), observation(SensorFixtures.TARGET, ScanTier.DEEP, 1));
        ledger.share(new TickStamp(1), 64);

        ContactRecord received = pilotKnowledge.of(SensorFixtures.TARGET).orElseThrow();
        // The Helm holds neither SENSORS nor WEAPONS. The Science officer's analysis must not end
        // up in the pilot's store at all — the projector would refuse to disclose it, but a store
        // that quietly accumulates other people's intelligence is one careless consumer away from
        // a leak.
        assertTrue(received.believed().stream().noneMatch(field -> field.field()
                        == dev.voidcraft.model.sensor.KnowledgeField.SHIELD_FREQUENCY_EXACT),
                "the exact frequency is not the pilot's");
        // ADR-0191 (plan 3.9, R1): Tactical earns everything Science does, so it keeps the shared frequency.
        assertTrue(gunnerKnowledge.of(SensorFixtures.TARGET).orElseThrow().believed().stream()
                        .anyMatch(field -> field.field()
                                == dev.voidcraft.model.sensor.KnowledgeField.SHIELD_FREQUENCY_EXACT),
                "Tactical keeps what Science shared");
        assertTrue(received.believed().stream().noneMatch(field -> field.field()
                        == dev.voidcraft.model.sensor.KnowledgeField.CREW_COUNT));
        assertTrue(received.believed().stream().anyMatch(field -> field.field()
                        == dev.voidcraft.model.sensor.KnowledgeField.PRESENCE),
                "what both roles earn still arrives");
    }

    @Test
    @DisplayName("a shared contact does not carry the sharer's bearing to another hull")
    void sharingDropsObserverRelativeFields() {
        KnowledgeLedger ledger = ledger();
        ObserverContext scanner = ObserverContext.seated(new ObserverId(1L),
                new dev.voidcraft.model.actor.ActorKey(1L), SensorFixtures.OWN_SHIP,
                StationRoles.SCIENCE, 500L,
                dev.voidcraft.model.station.StationPermissions.standard(), SharePolicy.ALLIANCE);
        ObserverContext crewmate = SensorFixtures.tactical(2L);
        ObserverContext ally = ObserverContext.seated(new ObserverId(3L),
                new dev.voidcraft.model.actor.ActorKey(3L), SensorFixtures.ALLIED_SHIP,
                StationRoles.SCIENCE, 500L,
                dev.voidcraft.model.station.StationPermissions.standard(), SharePolicy.ALLIANCE);
        ledger.register(scanner);
        ObserverKnowledge crewKnowledge = ledger.register(crewmate);
        ObserverKnowledge allyKnowledge = ledger.register(ally);
        ledger.observe(scanner.id(), observation(SensorFixtures.TARGET, ScanTier.BETTER, 1));
        ledger.share(new TickStamp(1), 64);

        assertTrue(crewKnowledge.of(SensorFixtures.TARGET).orElseThrow().believed().stream()
                        .anyMatch(field -> field.field()
                                == dev.voidcraft.model.sensor.KnowledgeField.BEARING),
                "a crewmate on the same hull shares the sharer's vantage point");
        assertTrue(allyKnowledge.of(SensorFixtures.TARGET).orElseThrow().believed().stream()
                        .noneMatch(field -> field.field()
                                == dev.voidcraft.model.sensor.KnowledgeField.BEARING),
                "an ally on another hull would be pointed the wrong way");
        assertTrue(allyKnowledge.of(SensorFixtures.TARGET).orElseThrow().believed().stream()
                        .noneMatch(field -> field.field()
                                == dev.voidcraft.model.sensor.KnowledgeField.RANGE_BAND));
    }

    @Test
    @DisplayName("sharing cannot fill a receiver's deep-contact budget")
    void sharingRespectsTheDeepCap() {
        KnowledgeLedger ledger = ledger();
        ObserverContext scanner = SensorFixtures.science(1L);
        ObserverContext crewmate = SensorFixtures.observer(2L, SensorFixtures.OWN_SHIP,
                StationRoles.SCIENCE, 0L);
        ledger.register(scanner);
        ObserverKnowledge crewKnowledge = ledger.register(crewmate);
        int deepCap = KnowledgeBudget.PATROL.maximumDeepContacts();
        for (int index = 0; index <= deepCap + 2; index++) {
            ledger.observe(scanner.id(),
                    observation(new ShipKey(4500L + index), ScanTier.DEEP, 1));
        }
        ledger.share(new TickStamp(1), 64);
        assertTrue(crewKnowledge.deepContacts() <= deepCap,
                "a crewmate ended up with " + crewKnowledge.deepContacts() + " deep contacts");
    }

    @Test
    @DisplayName("re-registering an observer in a different seat is refused, not silently ignored")
    void registerRefusesASeatChange() {
        KnowledgeLedger ledger = ledger();
        ObserverContext science = SensorFixtures.science(1L);
        ledger.register(science);
        assertThrows(IllegalArgumentException.class,
                () -> ledger.register(SensorFixtures.observer(1L, SensorFixtures.OWN_SHIP,
                        StationRoles.HELM, 0L)));
        assertEquals(StationRoles.SCIENCE,
                ledger.knowledgeOf(science.id()).orElseThrow().context().role());
    }

    @Test
    @DisplayName("a reseat carries the version forward, so the client is told to drop the set")
    void reseatAdvancesTheVersion() {
        KnowledgeLedger ledger = ledger();
        ObserverContext science = SensorFixtures.science(1L);
        ObserverKnowledge before = ledger.register(science);
        ledger.observe(science.id(), observation(SensorFixtures.TARGET, ScanTier.DEEP, 1));
        long acknowledged = before.version();
        assertTrue(acknowledged > 0L);

        ObserverKnowledge after = ledger.reseat(science.id(),
                SensorFixtures.observer(1L, SensorFixtures.OWN_SHIP, StationRoles.HELM, 0L),
                new TickStamp(2)).orElseThrow();
        assertEquals(0, after.size());
        assertTrue(after.version() >= acknowledged,
                "a version that goes backwards leaves the client holding a dropped contact");
    }

    @Test
    @DisplayName("ageing examines only the contacts whose deadline arrived")
    void ageingIsIndexedNotSwept() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        for (int index = 0; index < 8; index++) {
            ledger.observe(observer.id(),
                    observation(new ShipKey(4700L + index), ScanTier.BASIC, 1 + index));
        }
        assertEquals(8, knowledge.scheduledContacts());
        assertEquals(0, knowledge.due(new TickStamp(9)).size(),
                "nothing is examined before the first deadline");
        long firstDeadline = 1L + POLICY.degradeAfterTicks();
        assertEquals(1, knowledge.due(new TickStamp(firstDeadline)).size(),
                "exactly one contact is examined, not all eight");
        ledger.tick(new TickStamp(firstDeadline));
        assertEquals(8, knowledge.scheduledContacts(),
                "the examined contact is re-indexed rather than dropped from the index");
    }

    @Test
    @DisplayName("re-observing a contact whose deadline has passed leaves one index entry, not two")
    void reobservationDoesNotOrphanAnIndexEntry() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 0));
        // No tick() in between, so the contact is written again while its old deadline is already
        // in the past. A recomputed key would look up a bucket the entry was never in.
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 100));
        assertEquals(1, knowledge.scheduledContacts());
        assertEquals(1, knowledge.due(new TickStamp(200)).size(),
                "a contact must not be due twice");
    }

    @Test
    @DisplayName("a shared contact never carries more depth than the sharer holds")
    void sharingDoesNotDeepen() {
        KnowledgeLedger ledger = ledger();
        ObserverContext scanner = SensorFixtures.science(1L);
        ObserverContext crewmate = SensorFixtures.helm(2L);
        ledger.register(scanner);
        ObserverKnowledge crewKnowledge = ledger.register(crewmate);
        ledger.observe(scanner.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 1));
        ledger.share(new TickStamp(1), 64);
        assertEquals(ScanTier.BASIC, crewKnowledge.of(SensorFixtures.TARGET).orElseThrow().tier());
    }

    @Test
    @DisplayName("alliance sharing reaches an allied hull; a private contact reaches nobody")
    void alliancePolicy() {
        KnowledgeLedger ledger = ledger();
        ObserverContext scanner = ObserverContext.seated(new ObserverId(1L),
                new dev.voidcraft.model.actor.ActorKey(1L), SensorFixtures.OWN_SHIP,
                StationRoles.SCIENCE, 500L,
                dev.voidcraft.model.station.StationPermissions.standard(), SharePolicy.ALLIANCE);
        ObserverContext ally = ObserverContext.seated(new ObserverId(2L),
                new dev.voidcraft.model.actor.ActorKey(2L), SensorFixtures.ALLIED_SHIP,
                StationRoles.SCIENCE, 500L,
                dev.voidcraft.model.station.StationPermissions.standard(), SharePolicy.ALLIANCE);
        ObserverContext neutral = ObserverContext.seated(new ObserverId(3L),
                new dev.voidcraft.model.actor.ActorKey(3L), new ShipKey(66L),
                StationRoles.SCIENCE, 0L,
                dev.voidcraft.model.station.StationPermissions.standard(), SharePolicy.ALLIANCE);
        ledger.register(scanner);
        ObserverKnowledge allyKnowledge = ledger.register(ally);
        ObserverKnowledge neutralKnowledge = ledger.register(neutral);

        ledger.observe(scanner.id(), observation(SensorFixtures.TARGET, ScanTier.BETTER, 1));
        ledger.share(new TickStamp(1), 64);
        assertEquals(Provenance.ALLY_SHARED,
                allyKnowledge.of(SensorFixtures.TARGET).orElseThrow().provenance());
        assertTrue(neutralKnowledge.of(SensorFixtures.TARGET).isEmpty());
    }

    @Test
    @DisplayName("sharing stops at its budget rather than running to completion")
    void sharingIsBounded() {
        KnowledgeLedger ledger = ledger();
        ObserverContext scanner = SensorFixtures.science(1L);
        ledger.register(scanner);
        ledger.register(SensorFixtures.tactical(2L));
        ledger.register(SensorFixtures.helm(3L));
        for (int index = 0; index < 4; index++) {
            ledger.observe(scanner.id(), observation(new ShipKey(5000L + index), ScanTier.BASIC, 1));
        }
        assertEquals(3, ledger.share(new TickStamp(1), 3));
    }

    @Test
    @DisplayName("a target that goes away is lost only for the observers that held it")
    void targetGoneReachesHoldersOnly() {
        KnowledgeLedger ledger = ledger();
        ObserverContext holder = SensorFixtures.science(1L);
        ObserverContext blind = SensorFixtures.observer(2L, new ShipKey(77L),
                StationRoles.SCIENCE, 0L);
        ObserverKnowledge holderKnowledge = ledger.register(holder);
        ledger.register(blind);
        ledger.observe(holder.id(), observation(SensorFixtures.TARGET, ScanTier.BETTER, 1));

        assertEquals(1, ledger.targetGone(SensorFixtures.TARGET, ContactCause.TARGET_DESTROYED,
                new TickStamp(2)));
        assertEquals(ContactState.LOST,
                holderKnowledge.of(SensorFixtures.TARGET).orElseThrow().state());
    }

    @Test
    @DisplayName("a permission change drops the whole set; so does a transfer to another ship")
    void reseatDropsKnowledge() {
        KnowledgeLedger ledger = ledger();
        ObserverContext science = SensorFixtures.science(1L);
        ledger.register(science);
        ledger.observe(science.id(), observation(SensorFixtures.TARGET, ScanTier.DEEP, 1));
        ledger.observe(science.id(), observation(SensorFixtures.TARGET, ScanTier.DEEP, 2));

        ObserverContext moved = SensorFixtures.observer(1L, SensorFixtures.OWN_SHIP,
                StationRoles.HELM, 0L);
        ObserverKnowledge after = ledger.reseat(science.id(), moved, new TickStamp(3)).orElseThrow();
        assertEquals(0, after.size());
        assertEquals(StationRoles.HELM, after.context().role());

        ledger.observe(moved.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 4));
        ObserverContext transferred = SensorFixtures.observer(1L, new ShipKey(88L),
                StationRoles.HELM, 0L);
        assertEquals(0,
                ledger.reseat(moved.id(), transferred, new TickStamp(5)).orElseThrow().size());
    }

    @Test
    @DisplayName("a record cannot hold a value its own tier does not grant, or too many of one")
    void recordInvariantsAreEnforced() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.DEEP, 1));
        ContactRecord deep = knowledge.of(SensorFixtures.TARGET).orElseThrow();

        // This is where the precision rule actually bites: the record itself refuses to hold a
        // deep-earned value at a shallower tier, so no projector downstream can be handed one.
        assertThrows(IllegalArgumentException.class, () -> new ContactRecord(
                deep.token(), deep.target(), deep.state(), ScanTier.BETTER, deep.observedTier(),
                deep.confidence(), deep.lastObserved(), deep.provenance(), deep.share(),
                deep.estimate(), deep.believed(), 0, false));

        List<BelievedField> tooMany = new java.util.ArrayList<>();
        BelievedField cells = deep.believed().stream()
                .filter(field -> field.field()
                        == dev.voidcraft.model.sensor.KnowledgeField.SUBSYSTEM_CELLS)
                .findFirst().orElseThrow();
        for (int index = 0; index < 100; index++) {
            tooMany.add(cells);
        }
        assertThrows(IllegalArgumentException.class, () -> new ContactRecord(
                deep.token(), deep.target(), deep.state(), deep.tier(), deep.observedTier(),
                deep.confidence(), deep.lastObserved(), deep.provenance(), deep.share(),
                deep.estimate(), tooMany, 0, false));
    }

    @Test
    @DisplayName("a token carries no cross-observer meaning and is not the ship key")
    void tokensAreNotCorrelatable() {
        KnowledgeLedger ledger = ledger();
        ObserverContext first = SensorFixtures.science(1L);
        ObserverContext second = SensorFixtures.observer(2L, new ShipKey(77L),
                StationRoles.SCIENCE, 0L);
        ObserverKnowledge firstKnowledge = ledger.register(first);
        ObserverKnowledge secondKnowledge = ledger.register(second);
        ledger.observe(first.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 1));
        ledger.observe(second.id(), observation(new ShipKey(6002L), ScanTier.BASIC, 1));
        ledger.observe(second.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 1));

        var firstToken = firstKnowledge.of(SensorFixtures.TARGET).orElseThrow().token();
        var secondToken = secondKnowledge.of(SensorFixtures.TARGET).orElseThrow().token();
        assertNotEquals(SensorFixtures.TARGET.value(), firstToken.value(),
                "a token must not be derived from the ship it names");
        assertNotEquals(firstToken, secondToken,
                "the same hull acquired in a different order gets a different token");
        // The reverse is the property that matters: an equal token value means nothing across
        // observers, because each observer's token space is its own acquisition order.
        assertEquals(SensorFixtures.TARGET,
                ledger.resolve(first.id(), firstToken).orElseThrow().target());
        assertEquals(new ShipKey(6002L),
                ledger.resolve(second.id(), firstToken).orElseThrow().target());
    }

    @Test
    @DisplayName("a token resolves only for the observer that holds it")
    void tokensAreScopedToOneObserver() {
        KnowledgeLedger ledger = ledger();
        ObserverContext first = SensorFixtures.science(1L);
        ObserverContext second = SensorFixtures.observer(2L, new ShipKey(77L),
                StationRoles.SCIENCE, 0L);
        ObserverKnowledge firstKnowledge = ledger.register(first);
        ledger.register(second);
        ledger.observe(first.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 1));
        var token = firstKnowledge.of(SensorFixtures.TARGET).orElseThrow().token();

        assertTrue(ledger.resolve(first.id(), token).isPresent());
        assertTrue(ledger.resolve(second.id(), token).isEmpty());
    }

    @Test
    @DisplayName("the version advances on every change and on nothing else")
    void versionTracksChange() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        assertEquals(0L, knowledge.version());
        ledger.observe(observer.id(), observation(SensorFixtures.TARGET, ScanTier.BASIC, 1));
        long afterAcquire = knowledge.version();
        assertTrue(afterAcquire > 0L);
        ledger.tick(new TickStamp(2));
        assertEquals(afterAcquire, knowledge.version(), "a quiet tick is not a change");
        ledger.tick(new TickStamp(1 + POLICY.degradeAfterTicks()));
        assertTrue(knowledge.version() > afterAcquire);
    }

    @Test
    @DisplayName("every registered observer's contact set stays inside the tier cap")
    void setsStayBounded() {
        KnowledgeLedger ledger = ledger();
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);
        for (int index = 0; index < KnowledgeBudget.PATROL.maximumContacts() * 3; index++) {
            ledger.observe(observer.id(),
                    observation(new ShipKey(7000L + index), ScanTier.BASIC, 1 + index));
        }
        assertTrue(knowledge.size() <= KnowledgeBudget.PATROL.maximumContacts());
        assertTrue(knowledge.deepContacts() <= KnowledgeBudget.PATROL.maximumDeepContacts());
        assertEquals(knowledge.size(), knowledge.scheduledContacts(),
                "every held contact stays indexed for its next deadline");
    }
}
