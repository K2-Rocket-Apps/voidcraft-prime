package dev.voidcraft.persistence.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KnowledgePersistenceTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;
    private static final ShipKey TARGET = new ShipKey(4242L);
    private static final ShipKey OWN_SHIP = new ShipKey(11L);

    private final KnowledgeCodec codec = new KnowledgeCodec();
    private final KnowledgePersister persister = new KnowledgePersister(POLICY);

    private static ObserverContext observer(long id, ShipKey ship, StationRole role) {
        return ObserverContext.seated(new ObserverId(id), new ActorKey(id), ship, role, 0L,
                StationPermissions.standard(), SharePolicy.CREW);
    }

    private static ShipTruth truth() {
        return ShipTruth.of(TARGET, new WorldPoint(1234.5, 60.0, -900.25),
                        new WorldVector(3.5, 0.0, -1.25), 64.0)
                .scalar(KnowledgeField.SHIELD_PRESENCE, 1L, 1L)
                .scalar(KnowledgeField.SHIELD_STRENGTH_BAND, 6000L, 10_000L)
                .scalar(KnowledgeField.SHIELD_FREQUENCY_EXACT, 937L, 1024L)
                .scalar(KnowledgeField.CREW_COUNT, 42L, 1024L)
                .vector(KnowledgeField.SUBSYSTEM_CELLS, 13L, 5L, -7L)
                .build();
    }

    private static Observation observation(ObserverContext observer, ScanTier tier, long tick) {
        return Observation.genuine(TARGET, tier, Confidence.FULL,
                new ContactEstimate(new WorldPoint(1234.5, 60.0, -900.25),
                        new WorldVector(3.5, 0.0, -1.25), 4.0, 0.5, 64.0),
                Provenance.OWN_SENSORS,
                TruthReduction.reduce(truth(), new ObservationGeometry(900.0, 45.0, true), tier,
                        observer.grants()),
                new TickStamp(tick));
    }

    private ObserverKnowledge live(ObserverContext observer, ScanTier tier, long tick) {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ObserverKnowledge knowledge = ledger.register(observer);
        ledger.observe(observer.id(), observation(observer, tier, tick));
        return knowledge;
    }

    @Test
    @DisplayName("a saved contact set survives a round trip through the codec")
    void codecRoundTrip() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        KnowledgeSnapshot snapshot =
                persister.capture(live(science, ScanTier.DEEP, 5), new TickStamp(7));
        KnowledgeSnapshot decoded = codec.decode(codec.encode(snapshot));
        assertEquals(snapshot.observer(), decoded.observer());
        assertEquals(snapshot.ship(), decoded.ship());
        assertEquals(snapshot.version(), decoded.version());
        assertEquals(snapshot.ageTicks(), decoded.ageTicks());
        assertEquals(snapshot.contacts().size(), decoded.contacts().size());
        ContactRecord before = snapshot.contacts().get(0);
        ContactRecord after = decoded.contacts().get(0);
        assertEquals(before.token(), after.token());
        assertEquals(before.target(), after.target());
        assertEquals(before.tier(), after.tier());
        assertEquals(before.believed(), after.believed());
        assertEquals(before.estimate(), after.estimate());
    }

    @Test
    @DisplayName("a reconnect ages contacts by the gap rather than restoring them untouched")
    void reconnectAges() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        KnowledgeSnapshot snapshot =
                persister.capture(live(science, ScanTier.DEEP, 5), new TickStamp(5));
        assertEquals(0, snapshot.ageTicks().get(0));

        // A gap of one tier-drop interval is past the degrade threshold and short of the stale
        // one, so the contact comes back degraded and one tier shallower.
        ObserverKnowledge restored = persister.restore(snapshot, science, KnowledgeBudget.PATROL,
                new TickStamp(1000), POLICY.tierDropTicks());
        ContactRecord record = restored.of(TARGET).orElseThrow();
        assertEquals(ContactState.DEGRADED, record.state());
        assertEquals(POLICY.tierDropTicks(), record.ageTicks(new TickStamp(1000)));
        assertEquals(ScanTier.BETTER, record.tier(), "a shed tier stays shed across a reconnect");
        assertTrue(record.believed().stream().noneMatch(
                field -> field.field() == KnowledgeField.SHIELD_FREQUENCY_EXACT),
                "the exact frequency does not come back with the reconnect");
    }

    @Test
    @DisplayName("a contact that would already be forgotten is not restored at all")
    void longAbsenceForgets() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        KnowledgeSnapshot snapshot =
                persister.capture(live(science, ScanTier.DEEP, 5), new TickStamp(5));
        ObserverKnowledge restored = persister.restore(snapshot, science, KnowledgeBudget.PATROL,
                new TickStamp(100_000), POLICY.forgetAfterTicks());
        assertEquals(0, restored.size());
    }

    @Test
    @DisplayName("a restored contact never comes back healthier than it was saved")
    void restoreDoesNotHeal() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        ObserverKnowledge knowledge = live(science, ScanTier.BASIC, 5);
        assertEquals(ContactState.ACQUIRING, knowledge.of(TARGET).orElseThrow().state());
        KnowledgeSnapshot snapshot = persister.capture(knowledge, new TickStamp(5));
        ObserverKnowledge restored = persister.restore(snapshot, science, KnowledgeBudget.PATROL,
                new TickStamp(50), 0);
        assertEquals(ContactState.ACQUIRING, restored.of(TARGET).orElseThrow().state());
    }

    @Test
    @DisplayName("restoring onto another observer or another ship is refused, not downgraded")
    void restoreIsScoped() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        KnowledgeSnapshot snapshot =
                persister.capture(live(science, ScanTier.DEEP, 5), new TickStamp(5));

        ObserverContext other = observer(2L, OWN_SHIP, StationRoles.SCIENCE);
        assertThrows(IllegalArgumentException.class, () -> persister.restore(
                snapshot, other, KnowledgeBudget.PATROL, new TickStamp(10), 0));

        ObserverContext moved = observer(1L, new ShipKey(99L), StationRoles.SCIENCE);
        assertThrows(IllegalArgumentException.class, () -> persister.restore(
                snapshot, moved, KnowledgeBudget.PATROL, new TickStamp(10), 0));
    }

    @Test
    @DisplayName("a role change across a reconnect withholds what the new role has not earned")
    void restoreRespectsTheNewRole() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        KnowledgeSnapshot snapshot =
                persister.capture(live(science, ScanTier.DEEP, 5), new TickStamp(5));
        ObserverContext helm = observer(1L, OWN_SHIP, StationRoles.HELM);
        ObserverKnowledge restored = persister.restore(snapshot, helm, KnowledgeBudget.PATROL,
                new TickStamp(6), 1);
        // The record still holds what Science earned; the projector is what refuses to disclose it
        // to Helm, and the disclosure tests cover that. What matters here is that the restore does
        // not silently widen the grants: the restored context is the Helm one.
        assertEquals(StationRoles.HELM, restored.context().role());
        assertTrue(restored.context().grants().stream()
                .noneMatch(domain -> domain.name().equals("SENSORS")));
    }

    @Test
    @DisplayName("a corrupted, truncated, or re-versioned save is refused rather than parsed")
    void corruptionIsRefused() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        byte[] encoded = codec.encode(
                persister.capture(live(science, ScanTier.DEEP, 5), new TickStamp(5)));

        byte[] flipped = encoded.clone();
        flipped[flipped.length - 1] ^= 0x40;
        assertThrows(CorruptKnowledgeDataException.class, () -> codec.decode(flipped));

        byte[] truncated = new byte[encoded.length - 5];
        System.arraycopy(encoded, 0, truncated, 0, truncated.length);
        assertThrows(CorruptKnowledgeDataException.class, () -> codec.decode(truncated));

        assertThrows(CorruptKnowledgeDataException.class, () -> codec.decode(new byte[4]));

        byte[] reVersioned = encoded.clone();
        reVersioned[11] = (byte) (KnowledgeCodec.CURRENT_VERSION + 1);
        assertThrows(RuntimeException.class, () -> codec.decode(reVersioned));
    }

    @Test
    @DisplayName("a save file that claims an impossible contact count is refused before allocating")
    void countsAreBounded() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        byte[] encoded = codec.encode(
                persister.capture(live(science, ScanTier.DEEP, 5), new TickStamp(5)));
        byte[] tampered = encoded.clone();
        // The contact count sits after the checksum, version, observer, ship, and set version.
        int offset = 8 + 4 + 8 + 8 + 8;
        tampered[offset] = (byte) 0x7F;
        tampered[offset + 1] = (byte) 0xFF;
        tampered[offset + 2] = (byte) 0xFF;
        tampered[offset + 3] = (byte) 0xFF;
        assertThrows(CorruptKnowledgeDataException.class, () -> codec.decode(tampered));
    }

    @Test
    @DisplayName("a saved snapshot cannot claim more ages than contacts")
    void snapshotShapeIsChecked() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        KnowledgeSnapshot snapshot =
                persister.capture(live(science, ScanTier.DEEP, 5), new TickStamp(5));
        assertThrows(IllegalArgumentException.class, () -> new KnowledgeSnapshot(
                snapshot.observer(), snapshot.ship(), snapshot.version(), snapshot.contacts(),
                java.util.List.of()));
        assertThrows(IllegalArgumentException.class, () -> new KnowledgeSnapshot(
                snapshot.observer(), snapshot.ship(), snapshot.version(), snapshot.contacts(),
                java.util.List.of(-1)));
    }

    @Test
    @DisplayName("a restored set keeps its tokens, so the client's own references still resolve")
    void tokensSurviveAReconnect() {
        ObserverContext science = observer(1L, OWN_SHIP, StationRoles.SCIENCE);
        ObserverKnowledge before = live(science, ScanTier.BETTER, 5);
        var token = before.of(TARGET).orElseThrow().token();
        KnowledgeSnapshot snapshot = persister.capture(before, new TickStamp(5));
        ObserverKnowledge after = persister.restore(codec.decode(codec.encode(snapshot)), science,
                KnowledgeBudget.PATROL, new TickStamp(20), 10);
        assertEquals(token, after.byToken(token).orElseThrow().token());
        assertNotEquals(0L, after.version());
    }
}
