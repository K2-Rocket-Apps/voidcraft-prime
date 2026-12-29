package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactPayloadCodec;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.SpoofEffect;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactCause;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The payload threat model: no hidden number reaches a client that has not earned it.
 *
 * <p>The method is deliberately crude, because a subtle check is a check that can be fooled. Every
 * secret in the fixture is a distinctive 64-bit value; the sweep encodes the real wire payload and
 * scans the bytes for each secret in every alignment. A field that leaked would have to be encoded
 * in some other representation entirely to escape it.
 */
class KnowledgeLeakTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;
    private final ContactPayloadCodec codec = new ContactPayloadCodec();
    private final ContactProjector projector = new ContactProjector(POLICY);

    /** Whether an eight-byte value appears anywhere in a payload, at any alignment. */
    private static boolean contains(byte[] payload, long secret) {
        byte[] needle = new byte[Long.BYTES];
        for (int index = 0; index < Long.BYTES; index++) {
            needle[index] = (byte) (secret >>> (56 - 8 * index));
        }
        outer:
        for (int start = 0; start + needle.length <= payload.length; start++) {
            for (int index = 0; index < needle.length; index++) {
                if (payload[start + index] != needle[index]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static List<Long> leaks(byte[] payload, long[] secrets) {
        List<Long> found = new ArrayList<>();
        for (long secret : secrets) {
            if (contains(payload, secret)) {
                found.add(secret);
            }
        }
        return found;
    }

    private byte[] payloadFor(ObserverKnowledge knowledge, TickStamp now) {
        KnowledgeProjection projection = projector.project(knowledge, now);
        byte[] encoded = codec.encode(projection);
        assertEquals(projection, codec.decode(encoded), "the payload must round trip");
        return encoded;
    }

    @Test
    @DisplayName("no secret reaches any role at any tier it has not earned")
    void tierAndRoleSweep() {
        StationRole[] roles = {StationRoles.SCIENCE, StationRoles.TACTICAL, StationRoles.HELM,
            StationRoles.ENGINEERING, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL};
        ScanTier[] tiers = {ScanTier.BASIC, ScanTier.BETTER, ScanTier.DEEP};
        long observerId = 1L;
        for (StationRole role : roles) {
            for (ScanTier tier : tiers) {
                KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
                ObserverContext observer = KnowledgeFixtures.observer(observerId++, role);
                ObserverKnowledge knowledge = ledger.register(observer);
                ledger.observe(observer.id(),
                        KnowledgeFixtures.observation(observer, tier, 1));
                byte[] payload = payloadFor(knowledge, new TickStamp(1));

                List<Long> found = leaks(payload, KnowledgeFixtures.secrets());
                List<Long> permitted = permittedSecrets(role, tier);
                assertEquals(new java.util.HashSet<>(permitted), new java.util.HashSet<>(found),
                        role.id() + " at " + tier + " received " + found + ", expected "
                                + permitted);
            }
        }
    }

    /**
     * The only secrets a role may see, worked out from the roles rather than from the matrix, so
     * the sweep is an independent statement of the same policy rather than a restatement of it.
     */
    private static List<Long> permittedSecrets(StationRole role, ScanTier tier) {
        if (tier != ScanTier.DEEP) {
            return List.of();
        }
        List<Long> gunnery = List.of(0x0B0A_2000_0000_0022L, 0x0EA0_3000_0000_0031L);
        if (role.equals(StationRoles.SCIENCE) || role.equals(StationRoles.TACTICAL)) {
            // Plan 3.9 (ADR-0191, R1): Tactical is told everything Science is, beside its own gunnery data.
            List<Long> science = List.of(
                    KnowledgeFixtures.SECRET_FREQUENCY,
                    KnowledgeFixtures.SECRET_REACTOR_OUTPUT,
                    KnowledgeFixtures.SECRET_CREW,
                    KnowledgeFixtures.SECRET_CARGO,
                    KnowledgeFixtures.SECRET_SUBSYSTEM_HEALTH,
                    KnowledgeFixtures.SECRET_SHIELD_CHARGE,
                    0x50B5_9012_0000_0011L,
                    0x0B0E_7712_0000_0021L,
                    0x0CE1_1000_0000_0013L,
                    0x1A70_4000_0000_0041L);
            if (role.equals(StationRoles.SCIENCE)) {
                return science;
            }
            List<Long> both = new ArrayList<>(science);
            both.addAll(gunnery);
            return both;
        }
        return List.of();
    }

    @Test
    @DisplayName("the target's own ship key never appears in any payload, at any tier or role")
    void shipKeyIsNeverOnTheWire() {
        for (StationRole role : List.of(StationRoles.SCIENCE, StationRoles.TACTICAL,
                StationRoles.HELM)) {
            for (ScanTier tier : List.of(ScanTier.BASIC, ScanTier.BETTER, ScanTier.DEEP)) {
                KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
                ObserverContext observer = KnowledgeFixtures.observer(1L, role);
                ObserverKnowledge knowledge = ledger.register(observer);
                ledger.observe(observer.id(), KnowledgeFixtures.observation(observer, tier, 1));
                assertFalse(contains(payloadFor(knowledge, new TickStamp(1)),
                                KnowledgeFixtures.TARGET.value()),
                        role.id() + " at " + tier + " received the target's ship key");
            }
        }
    }

    @Test
    @DisplayName("a decayed deep contact stops carrying what its depth no longer grants")
    void decayStopsDisclosure() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = KnowledgeFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 0));
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 1));
        assertTrue(contains(payloadFor(knowledge, new TickStamp(1)),
                KnowledgeFixtures.SECRET_FREQUENCY));

        long shed = 1L + POLICY.tierDropTicks();
        ledger.tick(new TickStamp(shed));
        assertEquals(List.of(), leaks(payloadFor(knowledge, new TickStamp(shed)),
                KnowledgeFixtures.secrets()));
    }

    @Test
    @DisplayName("a role change empties the payload rather than laundering the old intelligence")
    void permissionChangeStopsDisclosure() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = KnowledgeFixtures.science(1L);
        ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 1));

        ObserverContext reseated = KnowledgeFixtures.observer(1L, StationRoles.HELM);
        ObserverKnowledge after =
                ledger.reseat(science.id(), reseated, new TickStamp(2)).orElseThrow();
        byte[] payload = payloadFor(after, new TickStamp(2));
        assertEquals(List.of(), leaks(payload, KnowledgeFixtures.secrets()));
        assertTrue(projector.project(after, new TickStamp(2)).contacts().isEmpty());
    }

    @Test
    @DisplayName("a crewmate receiving a shared contact receives only what the sharer holds")
    void sharedKnowledgeCarriesNoMoreThanItsSource() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = KnowledgeFixtures.science(1L);
        ObserverContext tactical = KnowledgeFixtures.tactical(2L);
        ledger.register(science);
        ObserverKnowledge tacticalKnowledge = ledger.register(tactical);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 1));
        ledger.share(new TickStamp(1), 16);

        // Science's own deep values were reduced under Science's grants. Tactical receives the
        // contact: what Science held, which Tactical's role also earns (ADR-0191), and none of
        // Tactical's own gunnery data, which Science never held to share.
        byte[] payload = payloadFor(tacticalKnowledge, new TickStamp(1));
        assertEquals(new java.util.HashSet<>(permittedSecrets(StationRoles.SCIENCE, ScanTier.DEEP)),
                new java.util.HashSet<>(leaks(payload, KnowledgeFixtures.secrets())),
                "sharing carries exactly what the sharer held and the receiver's role earns");
    }

    @Test
    @DisplayName("an electronic-warfare effect changes the payload and discloses no deception")
    void spoofingIsNotDisclosed() {
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(KnowledgeFixtures.OWN_SHIP, KnowledgeFixtures.TARGET,
                ScanTier.BETTER, Optional.empty(),
                new Confidence(400), Set.of(KnowledgeField.ESTIMATED_VELOCITY),
                new TickStamp(500L)));
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = KnowledgeFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(science);
        Observation distorted =
                overlay.distort(KnowledgeFixtures.OWN_SHIP, KnowledgeFixtures.observation(science, ScanTier.DEEP, 1));
        ledger.observe(science.id(), distorted);

        assertTrue(knowledge.of(KnowledgeFixtures.TARGET).orElseThrow().spoofed());
        byte[] payload = payloadFor(knowledge, new TickStamp(1));
        assertEquals(List.of(), leaks(payload, KnowledgeFixtures.secrets()));
        KnowledgeProjection projection = projector.project(knowledge, new TickStamp(1));
        assertEquals(ScanTier.BETTER, projection.contacts().get(0).tier());
        assertFalse(projection.contacts().get(0).carries(KnowledgeField.ESTIMATED_VELOCITY));
        // Nothing in the wire type can even express "this is a decoy".
        assertFalse(projection.toString().toLowerCase(java.util.Locale.ROOT).contains("spoof"));
    }

    @Test
    @DisplayName("a crewmate's store never accumulates intelligence their own role has not earned")
    void sharingDoesNotStockpileOtherRolesIntelligence() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = KnowledgeFixtures.science(1L);
        ObserverContext tactical = KnowledgeFixtures.tactical(2L);
        ledger.register(science);
        ObserverKnowledge tacticalKnowledge = ledger.register(tactical);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 1));
        ledger.share(new TickStamp(1), 16);

        // The payload was already clean because the projector re-checks. What this asserts is the
        // stronger property: the server's own per-observer store holds nothing unearned, so a
        // later consumer that reads the record directly cannot leak what a projector would have
        // filtered.
        for (var record : tacticalKnowledge.contacts()) {
            for (var believed : record.believed()) {
                assertTrue(dev.voidcraft.model.sensor.DisclosureMatrix.INSTANCE
                                .row(believed.field()).admits(tactical.grants()),
                        believed.field() + " is stored for a role that did not earn it");
            }
        }
    }

    @Test
    @DisplayName("an observer that never detected the target receives no payload for it at all")
    void undetectedTargetsAreInvisible() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext seer = KnowledgeFixtures.science(1L);
        ObserverContext blind = KnowledgeFixtures.observer(2L, StationRoles.SCIENCE);
        ledger.register(seer);
        ObserverKnowledge blindKnowledge = ledger.register(blind);
        ledger.observe(seer.id(), KnowledgeFixtures.observation(seer, ScanTier.DEEP, 1));

        byte[] payload = payloadFor(blindKnowledge, new TickStamp(1));
        assertEquals(List.of(), leaks(payload, KnowledgeFixtures.secrets()));
        assertTrue(projector.project(blindKnowledge, new TickStamp(1)).contacts().isEmpty());
    }

    @Test
    @DisplayName("a destroyed target's fate is not disclosed, and what was earned ages normally")
    void destructionIsNotAnnounced() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverContext science = KnowledgeFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(science);
        ledger.observe(science.id(), KnowledgeFixtures.observation(science, ScanTier.DEEP, 1));
        ledger.targetGone(KnowledgeFixtures.TARGET, ContactCause.TARGET_DESTROYED,
                new TickStamp(2));

        KnowledgeProjection projection = projector.project(knowledge, new TickStamp(2));
        assertEquals(dev.voidcraft.model.sensor.ContactState.LOST,
                projection.contacts().get(0).state());
        // The wire type has no field for why a contact was lost, so an observer cannot tell
        // destruction from an unload or from having simply lost the track. What the observer did
        // earn a tick earlier is still theirs: knowledge does not evaporate because the hull did,
        // and it decays on the same clock as any other memory.
        assertTrue(contains(codec.encode(projection), KnowledgeFixtures.SECRET_FREQUENCY));
        assertFalse(projection.toString().toLowerCase(java.util.Locale.ROOT)
                .contains("destroyed"));

        long shed = 1L + POLICY.tierDropTicks();
        ledger.tick(new TickStamp(shed));
        assertEquals(List.of(), leaks(payloadFor(knowledge, new TickStamp(shed)),
                KnowledgeFixtures.secrets()));
    }
}
