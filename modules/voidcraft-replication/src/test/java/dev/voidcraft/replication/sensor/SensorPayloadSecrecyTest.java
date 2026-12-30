package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactPayloadCodec;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SubsystemIdentity;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35's payload threat model, run against the real sweep rather than a hand-built ledger.
 *
 * <p>{@code KnowledgeLeakTest} proved the ledger and the codec keep a hand-assembled truth object
 * off the wire. This proves what that issue could not: that the <em>scanner</em> — which reads live
 * shield banks and a live component registry, and which now holds real component identities per
 * observer — does not put any of it on the wire either. The method is the same and deliberately
 * crude: every secret is a distinctive 64-bit value, the real payload is encoded, and the bytes are
 * scanned for it at every alignment.
 *
 * <p>The secrets this issue adds are worth naming. The target's {@code ShipKey}. Its components'
 * {@code ComponentKey}s, which a client that held one could use to ask the component registry about
 * a hull it has never seen. And its exact shield frequency, which is the single number that makes a
 * shield bypassable.
 */
class SensorPayloadSecrecyTest {

    private static final long SECRET_FREQUENCY_DECI_GHZ =
            Math.round(SweepWorld.SECRET_FREQUENCY_GHZ * 10.0);

    private final ContactPayloadCodec codec = new ContactPayloadCodec();
    private final ContactProjector projector = new ContactProjector(DecayPolicy.DEFAULT);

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

    private record Swept(SweepWorld world, ObserverContext observer, byte[] payload) {

        ContactProjection contact() {
            KnowledgeProjection projection = new ContactProjector(DecayPolicy.DEFAULT).project(
                    world.ledger.knowledgeOf(observer.id()).orElseThrow(), new TickStamp(410L));
            return projection.contacts().get(0);
        }
    }

    private Swept sweptFor(StationRole role) {
        SweepWorld world = SweepWorld.engagement();
        ObserverContext observer = world.seat(1L, role);
        world.run(10L, 400);
        KnowledgeProjection projection = projector.project(
                world.ledger.knowledgeOf(observer.id()).orElseThrow(), new TickStamp(410L));
        return new Swept(world, observer, codec.encode(projection));
    }

    @Test
    @DisplayName("the target's own identity never reaches any client, at any role")
    void theTargetsShipKeyNeverReachesTheWire() {
        for (StationRole role : StationRoles.builtIn()) {
            assertFalse(contains(sweptFor(role).payload(), SweepWorld.TARGET_SHIP.value()),
                    role + " received the target's ship key");
        }
    }

    @Test
    @DisplayName("no component identity reaches the wire, even for the role that named it")
    void componentKeysNeverReachTheWire() {
        Swept swept = sweptFor(StationRoles.SCIENCE);
        List<SubsystemIdentity> resolved = swept.world().discovered
                .discoveryOf(swept.observer().id(), SweepWorld.TARGET_SHIP)
                .orElseThrow()
                .subsystems();
        assertFalse(resolved.isEmpty(), "the fixture should have resolved some subsystems");
        for (SubsystemIdentity identity : resolved) {
            assertFalse(contains(swept.payload(), identity.component().value()),
                    identity.subsystemClass() + "'s component key reached the wire");
        }
    }

    @Test
    @DisplayName("a seat whose role holds SENSORS or WEAPONS earns the exact frequency; nobody else receives it")
    void onlySensorSeatsCarryTheFrequency() {
        assertTrue(contains(sweptFor(StationRoles.SCIENCE).payload(), SECRET_FREQUENCY_DECI_GHZ),
                "Science analysed the target and should hold the frequency");
        // ADR-0130: a single-seat Conn holds every domain, SENSORS among them, so its own analysis earns what
        // Science's does. It is the domain that decides, not the role's name.
        assertTrue(contains(sweptFor(StationRoles.CONN).payload(), SECRET_FREQUENCY_DECI_GHZ),
                "a Conn seat analyses with its own sensors and should hold the frequency");
        dev.voidcraft.model.station.StationPermissions permissions =
                dev.voidcraft.model.station.StationPermissions.standard();
        for (StationRole role : StationRoles.builtIn()) {
            if (permissions.allows(role, dev.voidcraft.model.station.CommandDomain.SENSORS)
                    || permissions.allows(role, dev.voidcraft.model.station.CommandDomain.WEAPONS)) {
                // ADR-0191 (plan 3.9, R1): Tactical is told everything Science is.
                continue;
            }
            assertFalse(contains(sweptFor(role).payload(), SECRET_FREQUENCY_DECI_GHZ),
                    role + " received an exact shield frequency it never earned");
        }
    }

    @Test
    @DisplayName("Tactical receives the reactor output once its scan is deep, as Science does (ADR-0191)")
    void tacticalCarriesTheReactorOutputAtDepth() {
        Swept tactical = sweptFor(StationRoles.TACTICAL);
        assertEquals(ScanTier.DEEP, tactical.world().ledger
                        .knowledgeOf(tactical.observer().id()).orElseThrow()
                        .of(SweepWorld.TARGET_SHIP).orElseThrow().tier(),
                "the scan did reach analysis depth");
        assertTrue(contains(tactical.payload(), SweepWorld.SECRET_GENERATION));
        assertFalse(contains(sweptFor(StationRoles.HELM).payload(), SweepWorld.SECRET_GENERATION),
                "a Helm seat still earns no deep fact");
    }

    @Test
    @DisplayName("cell-bearing fields reach exactly the roles the matrix grants them to")
    void cellsFollowTheMatrix() {
        ContactProjection science = sweptFor(StationRoles.SCIENCE).contact();
        assertTrue(science.carries(KnowledgeField.SUBSYSTEM_CELLS));
        assertFalse(science.carries(KnowledgeField.WEAPON_MOUNT_CELLS),
                "mount cells are Tactical's, not Science's");

        ContactProjection tactical = sweptFor(StationRoles.TACTICAL).contact();
        assertTrue(tactical.carries(KnowledgeField.WEAPON_MOUNT_CELLS));
        assertTrue(tactical.carries(KnowledgeField.STRUCTURAL_WEAKNESS));
        assertTrue(tactical.carries(KnowledgeField.SUBSYSTEM_CELLS), "ADR-0191: and every part Science is told");

        ContactProjection helm = sweptFor(StationRoles.HELM).contact();
        assertFalse(helm.carries(KnowledgeField.SUBSYSTEM_CELLS));
        assertFalse(helm.carries(KnowledgeField.WEAPON_MOUNT_CELLS));
        assertFalse(helm.carries(KnowledgeField.STRUCTURAL_WEAKNESS));
    }

    @Test
    @DisplayName("a decayed analysis stops carrying what its depth no longer grants")
    void decayDropsTheFrequency() {
        SweepWorld world = SweepWorld.engagement();
        ObserverContext science = world.seat(1L, StationRoles.SCIENCE);
        world.run(10L, 400);
        assertTrue(contains(codec.encode(projector.project(
                        world.ledger.knowledgeOf(science.id()).orElseThrow(),
                        new TickStamp(410L))),
                SECRET_FREQUENCY_DECI_GHZ));

        world.candidates.clear();
        world.runAndAge(410L, 200);
        assertFalse(contains(codec.encode(projector.project(
                        world.ledger.knowledgeOf(science.id()).orElseThrow(),
                        new TickStamp(610L))),
                SECRET_FREQUENCY_DECI_GHZ),
                "an analysis that has decayed must stop carrying the frequency it bought");
    }

    /**
     * The channel the sentinel sweep is structurally blind to, and which it therefore has to be
     * asked about directly. Confidence is not a {@code KnowledgeField}, so it passes the disclosure
     * matrix, the truth reduction and the projection's own validator unchecked — and it used to be
     * the raw signal, which is a product of the target's range and of its raised shields, reactor
     * output, speed and sensor mode. Two payloads that differ only in the target's behaviour must
     * be identical in it.
     */
    @Test
    @DisplayName("the payload does not change when the target's own behaviour does")
    void behaviourDoesNotReachTheWireThroughConfidence() {
        ContactProjection quiet = contactOf(SweepWorld.engagement(), StationRoles.HELM);
        ContactProjection loud = contactOf(SweepWorld.loudEngagement(), StationRoles.HELM);
        assertEquals(quiet.tier(), loud.tier(), "both reached the same depth");
        assertEquals(quiet.confidence(), loud.confidence(),
                "a Helm seat must not read the target's shields and reactor off its confidence");
    }

    @Test
    @DisplayName("nor when the target's range does")
    void rangeDoesNotReachTheWireThroughConfidence() {
        ContactProjection near = contactOf(SweepWorld.engagementAt(100.0), StationRoles.HELM);
        ContactProjection far = contactOf(SweepWorld.engagementAt(900.0), StationRoles.HELM);
        assertEquals(near.tier(), far.tier());
        assertEquals(near.confidence(), far.confidence(),
                "confidence at full resolution inverts to a range RANGE_BAND withholds");
    }

    private ContactProjection contactOf(SweepWorld world, StationRole role) {
        ObserverContext observer = world.seat(1L, role);
        world.run(10L, 400);
        return projector.project(
                        world.ledger.knowledgeOf(observer.id()).orElseThrow(),
                        new TickStamp(410L))
                .contacts()
                .get(0);
    }

    @Test
    @DisplayName("a client that never detected the target receives nothing about it")
    void anObserverWhoNeverLookedReceivesNothing() {
        Swept swept = sweptFor(StationRoles.SCIENCE);
        ObserverContext stranger = ObserverContext.seated(
                new dev.voidcraft.model.sensor.ObserverId(99L),
                new dev.voidcraft.model.actor.ActorKey(99L),
                SweepWorld.ALLY_SHIP,
                StationRoles.SCIENCE,
                0L,
                dev.voidcraft.model.station.StationPermissions.standard(),
                dev.voidcraft.model.sensor.SharePolicy.CREW);
        swept.world().ledger.register(stranger);
        byte[] payload = codec.encode(projector.project(
                swept.world().ledger.knowledgeOf(stranger.id()).orElseThrow(),
                new TickStamp(410L)));
        assertFalse(contains(payload, SweepWorld.TARGET_SHIP.value()));
        assertFalse(contains(payload, SECRET_FREQUENCY_DECI_GHZ));
    }
}
