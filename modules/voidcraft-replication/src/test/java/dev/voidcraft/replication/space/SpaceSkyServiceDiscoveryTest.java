package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.domain.content.ActivationSnapshot;
import dev.voidcraft.domain.content.DiscoveryLedger;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ActivationCause;
import dev.voidcraft.model.content.ActivationState;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.Discovery;
import dev.voidcraft.model.content.IonCurrent;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D9 through the service that composes it: what each observer is told about a hidden anomaly, asserted on the
 * bytes of the skies that would be sent, and what a restart, a reconnect, a reload and the durable cap do to it.
 */
class SpaceSkyServiceDiscoveryTest {

    private static final ActorKey ALICE = new ActorKey(11);
    private static final ActorKey BOB = new ActorKey(12);
    private static final ActorKey CAROL = new ActorKey(13);
    private static final ActorKey DAVE = new ActorKey(14);
    private static final CelestialKey ION = new CelestialKey("voidcraft", "ion_current");
    private static final CelestialKey CURRENT = new CelestialKey("voidcraft", "cradle_current");
    private static final CelestialKey SECOND = new CelestialKey("voidcraft", "second_current");
    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey LANDMARK = new CelestialKey("voidcraft", "first_rock");
    private static final SpaceSkyService.ObjectsPin PIN = new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1,
            true);
    /** The Cradle's ion current, as the default pack places it: centre (150000.5, 128.5, 400.5), radius 96. */
    private static final double CX = 150_000.5;
    private static final double CY = 128.5;
    private static final double CZ = 400.5;
    private static final SkyProjectionCodec CODEC = new SkyProjectionCodec();

    private SpaceSkyService service;
    private long tick;
    private final Map<ActorKey, ByteArrayOutputStream> wire = new HashMap<>();
    private final Map<ActorKey, List<Long>> sentAt = new HashMap<>();

    private static WorldPoint away(double metres) {
        return new WorldPoint(CX + metres, CY, CZ);
    }

    private static ContentContents pack(ContentLimits limits, ContentTuning tuning, CuratedObject... curated) {
        return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                List.of(new ContentType(ION, ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT, 8_000,
                        OptionalLong.empty()),
                        new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                                OptionalLong.empty())),
                List.of(), List.of(), List.of(curated), tuning, limits);
    }

    private static CuratedObject current() {
        return new CuratedObject(CURRENT, ION, 150_000, 128, 400, 96);
    }

    private static CuratedObject second() {
        return new CuratedObject(SECOND, ION, 150_000, 128, 400, 96);
    }

    private static ContentLimits records(int durable) {
        ContentLimits base = ContentLimits.standard();
        return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(), base.maxCurated(),
                base.maxAddressableObjects(), base.projectedPerObserver(), base.plannedCellCache(),
                base.cellsPerQuery(), base.maxActiveObjects(), base.realizationBlocksPerTick(),
                base.activationRangeMetres(), base.ticketedChunks(), durable, 32, 20_000);
    }

    @BeforeEach
    void setUp() {
        service = SpaceSkyService.standard();
        service.boot(Optional.empty(), new TickStamp(0));
        tick = 1;
    }

    /** One tick of one observer, recording the encoded bytes of any sky they would be sent. */
    private Optional<SkyProjection> observe(SpaceSkyService on, ActorKey observer, WorldPoint at) {
        Optional<SkyProjection> sky = on.observe(observer, at, new TickStamp(tick), Optional.empty());
        sky.ifPresent(sent -> {
            wire.computeIfAbsent(observer, unused -> new ByteArrayOutputStream()).writeBytes(CODEC.encode(sent));
            sentAt.computeIfAbsent(observer, unused -> new ArrayList<>()).add(tick);
        });
        return sky;
    }

    private void run(int ticks, Map<ActorKey, WorldPoint> observers) {
        for (int i = 0; i < ticks; i++) {
            observers.forEach((observer, at) -> observe(service, observer, at));
            tick++;
        }
    }

    private boolean heard(ActorKey observer) {
        byte[] bytes = wire.getOrDefault(observer, new ByteArrayOutputStream()).toByteArray();
        return indexOf(bytes, "cradle_current".getBytes(StandardCharsets.US_ASCII)) >= 0;
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static boolean told(SkyProjection sky) {
        return sky.bodies().stream().anyMatch(body -> body.key().equals(CURRENT));
    }

    @Nested
    @DisplayName("the wire: a hidden entry is never encoded for a player who has not discovered it")
    class Wire {

        @BeforeEach
        void content() {
            service.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current()), PIN, List.of(),
                    List.of(), List.of(),
                    new TickStamp(0));
        }

        @Test
        @DisplayName("Bob, 300 m outside the field, is never sent the entry in 400 ticks; Alice is sent it on the "
                + "tick she enters, not a refresh later")
        void secondObserverNeverHears() {
            Map<ActorKey, WorldPoint> observers = new HashMap<>();
            observers.put(ALICE, away(396.0));
            observers.put(BOB, away(396.0));
            run(100, observers);
            assertFalse(heard(ALICE), "she has not entered the field");
            assertFalse(heard(BOB));
            assertTrue(sentAt.get(ALICE).size() >= 2, "she was sent skies, they just lack the entry");
            long entered = tick;
            observers.put(ALICE, away(50.0));
            Optional<SkyProjection> onEntry = observe(service, ALICE, away(50.0));
            tick++;
            assertTrue(onEntry.isPresent(), "a sky is sent on the tick she entered");
            assertEquals(entered, sentAt.get(ALICE).get(sentAt.get(ALICE).size() - 1));
            assertTrue(told(onEntry.orElseThrow()), "and it holds the anomaly");
            assertTrue(heard(ALICE));
            run(300, observers);
            assertTrue(heard(ALICE));
            assertFalse(heard(BOB), "Bob never had a sky with the entry in it, in bytes, over 400 ticks");
            assertTrue(sentAt.get(BOB).size() >= 5, "Bob was sent skies throughout: " + sentAt.get(BOB).size());
        }

        @Test
        @DisplayName("Alice and Bob entering the field together are both told on that tick, and Carol far away is not")
        void twoEnteringTogether() {
            Map<ActorKey, WorldPoint> observers = new HashMap<>();
            observers.put(ALICE, away(2_000.0));
            observers.put(BOB, away(2_000.0));
            observers.put(CAROL, away(2_000.0));
            run(60, observers);
            assertFalse(heard(ALICE) || heard(BOB) || heard(CAROL));
            observers.put(ALICE, away(10.0));
            observers.put(BOB, away(-20.0));
            long together = tick;
            run(1, observers);
            assertEquals(together, sentAt.get(ALICE).get(sentAt.get(ALICE).size() - 1));
            assertEquals(together, sentAt.get(BOB).get(sentAt.get(BOB).size() - 1));
            assertTrue(heard(ALICE) && heard(BOB));
            run(200, observers);
            assertFalse(heard(CAROL), "she never entered");
        }

        @Test
        @DisplayName("a player who steps out of the field keeps the entry, as a glyph, and another player gets none")
        void keptAfterLeaving() {
            Map<ActorKey, WorldPoint> observers = new HashMap<>();
            observers.put(ALICE, away(10.0));
            observers.put(BOB, away(600.0));
            run(5, observers);
            observers.put(ALICE, away(600.0));
            run(100, observers);
            Optional<SkyProjection> later = observe(service, ALICE, away(2_500.0));
            tick++;
            Optional<SkyProjection> bobLater = observe(service, BOB, away(2_500.0));
            tick++;
            service.leave(ALICE, new TickStamp(tick));
            Optional<SkyProjection> reconnected = observe(service, ALICE, away(2_500.0));
            assertTrue(reconnected.orElseThrow().bodies().stream().anyMatch(body -> body.key().equals(CURRENT)),
                    "she found it once and it is hers");
            assertFalse(heard(BOB));
            assertTrue(later.isEmpty() || told(later.orElseThrow()));
            assertTrue(bobLater.isEmpty() || !told(bobLater.orElseThrow()));
        }

        @Test
        @DisplayName("a reconnect gives a full sky with the entry at the first send, and a new observer who was "
                + "never there is told nothing")
        void reconnect() {
            Map<ActorKey, WorldPoint> observers = new HashMap<>();
            observers.put(ALICE, away(10.0));
            run(30, observers);
            service.leave(ALICE, new TickStamp(tick));
            service.leave(BOB, new TickStamp(tick));
            tick += 100;
            Optional<SkyProjection> first = observe(service, ALICE, away(600.0));
            assertTrue(first.isPresent());
            assertTrue(told(first.orElseThrow()), "the very first sky after reconnecting holds it");
            Optional<SkyProjection> stranger = observe(service, DAVE, away(600.0));
            assertTrue(stranger.isPresent());
            assertFalse(told(stranger.orElseThrow()), "nobody else's discovery follows them in");
            assertFalse(heard(DAVE));
        }

        @Test
        @DisplayName("a restart that restores the ledger tells Alice at once and still not Bob")
        void restart() {
            observe(service, ALICE, away(10.0));
            tick++;
            List<Discovery> saved = service.discoverySnapshot();
            assertEquals(List.of(new Discovery(ALICE, CURRENT)), saved);
            SpaceSkyService restarted = SpaceSkyService.standard();
            restarted.boot(Optional.empty(), new TickStamp(0));
            restarted.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current()), PIN, List.of(),
                    saved, List.of(), new TickStamp(0));
            Optional<SkyProjection> alice = observe(restarted, ALICE, away(600.0));
            tick++;
            Optional<SkyProjection> bob = observe(restarted, BOB, away(600.0));
            assertTrue(told(alice.orElseThrow()));
            assertFalse(told(bob.orElseThrow()));
            assertEquals(List.of(), restarted.drainDiscoveries(), "a restore is not a discovery: no one is told again");
        }

        @Test
        @DisplayName("a reload that disables the type tells nobody, removing the anomaly keeps the record, and "
                + "putting it back tells Alice again without a second discovery")
        void reloads() {
            observe(service, ALICE, away(10.0));
            tick++;
            service.drainDiscoveries();
            ContentContents disabled = pack(ContentLimits.standard(), new ContentTuning(1_000, Set.of(ION)),
                    current());
            service.reloadContent(disabled, ContentContents.empty(), 0, new TickStamp(tick));
            tick += 20;
            Optional<SkyProjection> off = observe(service, ALICE, away(600.0));
            assertFalse(told(off.orElseThrow()), "switched off for everyone");
            ContentContents removed = pack(ContentLimits.standard(), ContentTuning.none());
            service.reloadContent(removed, ContentContents.empty(), 0, new TickStamp(tick));
            tick += 20;
            assertEquals(List.of(new Discovery(ALICE, CURRENT)), service.discoverySnapshot(),
                    "removing the declaration keeps what players found");
            assertEquals(1, service.discoveryReport().noLongerDeclared(), "inert, but counted and reported");
            assertEquals(1, service.discoveryReport().records());
            ContentContents back = pack(ContentLimits.standard(), ContentTuning.none(), current());
            service.reloadContent(back, ContentContents.empty(), 0, new TickStamp(tick));
            tick += 20;
            Optional<SkyProjection> again = observe(service, ALICE, away(600.0));
            assertTrue(told(again.orElseThrow()));
            assertEquals(List.of(), service.drainDiscoveries(), "no second discovery event");
        }
    }

    @Nested
    @DisplayName("discovery events and the durable cap")
    class Events {

        @Test
        @DisplayName("a discovery is one event, whoever else is in the field and however long they stay")
        void oneEventEach() {
            service.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current()), PIN, List.of(),
                    List.of(), List.of(),
                    new TickStamp(0));
            run(50, Map.of(ALICE, away(10.0), BOB, away(60.0)));
            List<SpaceSkyService.DiscoveryEvent> events = service.drainDiscoveries();
            assertEquals(2, events.size());
            assertTrue(events.stream().allMatch(event -> event.outcome() == DiscoveryLedger.Outcome.RECORDED));
            assertEquals(Set.of(ALICE, BOB), Set.of(events.get(0).player(), events.get(1).player()));
            assertEquals(CURRENT, events.get(0).object());
            assertEquals(List.of(), service.drainDiscoveries(), "drained");
        }

        @Test
        @DisplayName("the version the runtime writes the file on moves with a discovery, and with nothing else here")
        void stateVersionMovesWithADiscovery() {
            service.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current()), PIN, List.of(),
                    List.of(), List.of(),
                    new TickStamp(0));
            long before = service.stateVersion();
            run(5, Map.of(ALICE, away(600.0)));
            assertEquals(before, service.stateVersion(), "skies being sent are not state");
            run(1, Map.of(ALICE, away(10.0)));
            assertTrue(service.stateVersion() > before);
            long after = service.stateVersion();
            run(50, Map.of(ALICE, away(10.0)));
            assertEquals(after, service.stateVersion(), "staying in the field changes nothing");
        }

        @Test
        @DisplayName("two overlapping fields are both discovered by the one step into them")
        void overlappingFields() {
            service.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current(), second()), PIN,
                    List.of(), List.of(), List.of(),
                    new TickStamp(0));
            run(2, Map.of(ALICE, away(10.0)));
            assertEquals(2, service.drainDiscoveries().size());
            assertEquals(2, service.discoverySnapshot().size());
        }

        @Test
        @DisplayName("at the durable cap a new discovery is refused STATE_CAP once per pair however long the player "
                + "stays, the entry is not sent, the push still acts, and a realization defers")
        void cap() {
            ContentLimits limits = records(3);
            CuratedObject rock = new CuratedObject(LANDMARK, ROCK, 152_000, 128, 400, 12);
            List<ObjectState> states = List.of(new ObjectState(new CelestialKey("voidcraft", "old_rock"), true, false,
                    10, 5L, 100, 100, 100));
            List<Discovery> saved = List.of(new Discovery(new ActorKey(101), CURRENT),
                    new Discovery(new ActorKey(102), CURRENT));
            service.applyContent(pack(limits, ContentTuning.none(), current(), rock), PIN, states, saved, List.of(),
                    new TickStamp(0));
            RecordingRealizationWorld world = new RecordingRealizationWorld();
            Map<ActorKey, WorldPoint> observers = Map.of(ALICE, away(10.0),
                    BOB, new WorldPoint(152_000.5 - 12 - 100, 128.5, 400.5));
            for (int i = 0; i < 120; i++) {
                observers.forEach((observer, at) -> observe(service, observer, at));
                service.contentTick(new TickStamp(tick), world, List.copyOf(observers.values()));
                tick++;
            }
            List<SpaceSkyService.DiscoveryEvent> events = service.drainDiscoveries();
            assertEquals(1, events.size(), "reported once, not every tick: " + events);
            assertEquals(DiscoveryLedger.Outcome.STATE_CAP, events.get(0).outcome());
            assertEquals(1L, service.discoveryReport().refusedAtCap(),
                    "one pair refused is one, not one for each of the 120 ticks she stayed (review minor 5)");
            service.leave(ALICE, new TickStamp(tick));
            observe(service, ALICE, away(10.0));
            assertEquals(2L, service.discoveryReport().refusedAtCap(), "a new connection is a new report");
            assertEquals(1, service.drainDiscoveries().size());
            assertFalse(heard(ALICE), "an unrecorded discovery is not sent");
            assertEquals(2, service.discoverySnapshot().size(), "nothing recorded was lost");
            WorldVector push = service.ionAccelerationAt(away(10.0));
            assertTrue(push.length() > 0.0, "the current acts on her whether or not it was recorded");
            Optional<ActivationSnapshot.EntryView> landmark = service.activity().orElseThrow().entries().stream()
                    .filter(entry -> entry.key().equals(LANDMARK)).findFirst();
            assertEquals(ActivationState.DEFERRED, landmark.orElseThrow().state());
            assertEquals(ActivationCause.STATE_CAP, landmark.orElseThrow().cause());
        }
    }

    @Nested
    @DisplayName("diagnostics describe the anomaly and never change who is told")
    class Inspection {

        @Test
        @DisplayName("objects near lists the anomaly as hidden, never as told, even after a player discovered it, and "
                + "inspect says how many have")
        void hiddenInTheListing() {
            service.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current()), PIN, List.of(),
                    List.of(), List.of(),
                    new TickStamp(0));
            SpaceSkyService.NearbyObject before = service.objectsNear(away(300.0), 1_000, 10, tick, Optional.empty(),
                    Optional.empty()).objects().stream()
                    .filter(object -> object.key().equals(CURRENT)).findFirst().orElseThrow();
            assertEquals("anomaly", before.kind());
            assertFalse(before.projected());
            assertTrue(before.note().contains("hidden"), before.note());
            run(3, Map.of(ALICE, away(10.0)));
            SpaceSkyService.NearbyObject after = service.objectsNear(away(300.0), 1_000, 10, tick, Optional.empty(),
                    Optional.empty()).objects().stream()
                    .filter(object -> object.key().equals(CURRENT)).findFirst().orElseThrow();
            assertFalse(after.projected(), "a console's position has discovered nothing");
            assertEquals(1, service.discoverySnapshot().size(), "asking changed nothing it reports");
            List<String> lines = service.inspect(CURRENT, away(300.0), tick);
            assertTrue(lines.stream().anyMatch(line -> line.contains("discovered by 1 player")), lines.toString());
            assertTrue(lines.stream().anyMatch(line -> line.contains("0.30 m/s^2")), lines.toString());
            assertFalse(lines.stream().anyMatch(line -> line.contains("activation")), lines.toString());
        }

        @Test
        @DisplayName("run by a player who discovered the anomaly, objects near calls it told, not hidden (review "
                + "minor 6)")
        void asTheDiscoverer() {
            service.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current()), PIN, List.of(),
                    List.of(), List.of(),
                    new TickStamp(0));
            run(3, Map.of(ALICE, away(10.0)));
            SpaceSkyService.NearbyObject asConsole = service.objectsNear(away(300.0), 1_000, 10, tick,
                    Optional.empty(), Optional.empty()).objects().stream()
                    .filter(object -> object.key().equals(CURRENT)).findFirst().orElseThrow();
            assertFalse(asConsole.projected());
            SpaceSkyService.NearbyObject asAlice = service.objectsNear(away(300.0), 1_000, 10, tick,
                    Optional.of(ALICE), Optional.empty()).objects().stream()
                    .filter(object -> object.key().equals(CURRENT)).findFirst().orElseThrow();
            assertTrue(asAlice.projected(), asAlice.note());
            SpaceSkyService.NearbyObject asBob = service.objectsNear(away(300.0), 1_000, 10, tick,
                    Optional.of(BOB), Optional.empty()).objects().stream()
                    .filter(object -> object.key().equals(CURRENT)).findFirst().orElseThrow();
            assertFalse(asBob.projected());
            assertTrue(asBob.note().contains("hidden"), asBob.note());
        }

        @Test
        @DisplayName("an object exactly at the console's position is listed, as the sky tells it from there")
        void exactlyHere() {
            service.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current()), PIN, List.of(),
                    List.of(), List.of(),
                    new TickStamp(0));
            WorldPoint centre = new WorldPoint(CX, CY, CZ);
            SpaceSkyService.NearbyObject here = service.objectsNear(centre, 1_000, 10, tick, Optional.empty(),
                    Optional.empty()).objects().stream()
                    .filter(object -> object.key().equals(CURRENT)).findFirst().orElseThrow();
            assertEquals(0.0, here.distanceMetres());
            assertTrue(Double.isFinite(here.angularRadiusRadians()), String.valueOf(here.angularRadiusRadians()));
        }
    }

    @Nested
    @DisplayName("the push is where the field is")
    class Push {

        @Test
        @DisplayName("zero a metre outside the field, the seed's vector inside it, and the sum for two fields")
        void acceleration() {
            service.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current()), PIN, List.of(),
                    List.of(), List.of(),
                    new TickStamp(0));
            assertEquals(WorldVector.ZERO, service.ionAccelerationAt(away(96.001)));
            assertEquals(WorldVector.ZERO, service.ionAccelerationAt(away(97.0)));
            assertEquals(WorldVector.ZERO, service.ionAccelerationAt(new WorldPoint(0.5, 0.5, 0.5)));
            WorldVector inside = service.ionAccelerationAt(away(95.999));
            assertEquals(IonCurrent.STRENGTH_PER_TICK_SQUARED, inside.length(), 1.0e-15);
            assertEquals(0.0, inside.y(), 0.0);
            long seed = dev.voidcraft.model.content.ContentRandom.mix(
                    dev.voidcraft.model.content.ContentRandom.fnv1a(CURRENT.toString()));
            assertEquals(IonCurrent.accelerationPerTick(seed), inside, "the direction is the object's seed's");
            SpaceSkyService two = SpaceSkyService.standard();
            two.boot(Optional.empty(), new TickStamp(0));
            two.applyContent(pack(ContentLimits.standard(), ContentTuning.none(), current(), second()), PIN,
                    List.of(), List.of(), List.of(),
                    new TickStamp(0));
            WorldVector sum = two.ionAccelerationAt(away(10.0));
            long otherSeed = dev.voidcraft.model.content.ContentRandom.mix(
                    dev.voidcraft.model.content.ContentRandom.fnv1a(SECOND.toString()));
            WorldVector expected = IonCurrent.accelerationPerTick(seed).plus(IonCurrent.accelerationPerTick(otherSeed));
            assertEquals(expected.x(), sum.x(), 1.0e-18);
            assertEquals(expected.z(), sum.z(), 1.0e-18);
            assertNotEquals(IonCurrent.accelerationPerTick(seed), IonCurrent.accelerationPerTick(otherSeed));
        }

        @Test
        @DisplayName("a world with no content applied pushes nobody")
        void nothingApplied() {
            assertEquals(WorldVector.ZERO, service.ionAccelerationAt(away(10.0)));
        }
    }
}
