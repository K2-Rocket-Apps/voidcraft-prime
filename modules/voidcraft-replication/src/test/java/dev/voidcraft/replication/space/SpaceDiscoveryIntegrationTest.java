package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.domain.content.ActivationSnapshot;
import dev.voidcraft.domain.content.VesselRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Discovery;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.VesselBinding;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #38 slice 3 end to end in process (ADR-0109 D6, D9, D11): an object of every class goes from a glyph to real
 * blocks and back under one key; a reconnect, a restart and a second observer change nothing they should not; a
 * crowded belt with an anomaly and a vessel stays inside the byte budget; and a ship that goes away does not take its
 * binding with it. Everything is the real service over a world held in a map, and what is asserted is what each
 * observer would be sent.
 */
class SpaceDiscoveryIntegrationTest {

    private static final ActorKey ALICE = new ActorKey(11);
    private static final ActorKey BOB = new ActorKey(12);
    private static final CelestialKey ROCK_TYPE = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey YARD_TYPE = new CelestialKey("voidcraft", "yard");
    private static final CelestialKey HULK_TYPE = new CelestialKey("voidcraft", "hulk");
    private static final CelestialKey ION_TYPE = new CelestialKey("voidcraft", "ion_current");
    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "walk_rock");
    private static final CelestialKey STATION = new CelestialKey("voidcraft", "walk_station");
    private static final CelestialKey WRECK = new CelestialKey("voidcraft", "walk_wreck");
    private static final CelestialKey CURRENT = new CelestialKey("voidcraft", "walk_current");
    private static final CelestialKey HARNESS = new CelestialKey("voidcraft", "harness");
    private static final ShipKey SHIP = new ShipKey(5);
    private static final SpaceSkyService.ObjectsPin PIN = new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1,
            true);
    private static final SkyProjectionCodec CODEC = new SkyProjectionCodec();
    private static final long RANGE = 20_000;
    /** A simulated object's range: a player this far from its surface is within the world's own detail. */
    private static final double SIMULATED_METRES = 192.0;

    /** One object of each class, a hundred kilometres apart so that walking to one never nears another. */
    private record Placed(CelestialKey key, double z, double radius, boolean blockBuilt) {

        WorldPoint centre() {
            return new WorldPoint(0.5, 128.5, z + 0.5);
        }

        WorldPoint distantBy(double metres) {
            return new WorldPoint(0.5, 128.5, z + 0.5 - metres);
        }
    }

    private static final Placed ROCK_AT = new Placed(ROCK, 100_000, 24, true);
    private static final Placed STATION_AT = new Placed(STATION, 200_000, 40, true);
    private static final Placed WRECK_AT = new Placed(WRECK, 300_000, 22, true);
    private static final Placed CURRENT_AT = new Placed(CURRENT, 400_000, 96, false);
    private static final Placed HARNESS_AT = new Placed(HARNESS, 500_000, 6, false);

    static ContentContents walkPack() {
        return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                List.of(new ContentType(ROCK_TYPE, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, RANGE,
                        OptionalLong.empty()),
                        new ContentType(YARD_TYPE, ContentClass.STATION, 28, 44, SkyAppearance.STATION_STEEL, RANGE,
                                OptionalLong.empty()),
                        new ContentType(HULK_TYPE, ContentClass.DERELICT, 16, 26, SkyAppearance.DERELICT_RUST,
                                RANGE, OptionalLong.empty()),
                        new ContentType(ION_TYPE, ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT, RANGE,
                                OptionalLong.empty())),
                List.of(), List.of(),
                List.of(new CuratedObject(ROCK, ROCK_TYPE, 0, 128, 100_000, 24),
                        new CuratedObject(STATION, YARD_TYPE, 0, 128, 200_000, 40),
                        new CuratedObject(WRECK, HULK_TYPE, 0, 128, 300_000, 22),
                        new CuratedObject(CURRENT, ION_TYPE, 0, 128, 400_000, 96)),
                ContentTuning.none(), ContentLimits.standard(),
                List.of(new VesselDeclaration(HARNESS, SkyAppearance.VESSEL_HULL)));
    }

    /** A service, a world, a clock and everything every observer was sent, with what was built when it was sent. */
    static final class Stage {

        record Sent(long tick, WorldPoint at, SkyProjection sky, Set<CelestialKey> realized) {
        }

        final SpaceSkyService service;
        final RecordingRealizationWorld world;
        final Map<ActorKey, List<Sent>> sent = new HashMap<>();
        Optional<VesselPose> shipPose = Optional.empty();
        long tick;

        Stage(ContentContents contents) {
            this(contents, new RecordingRealizationWorld(), List.of(), List.of(), List.of());
        }

        Stage(ContentContents contents, RecordingRealizationWorld world, List<ObjectState> states,
                List<Discovery> discoveries, List<VesselBinding> bindings) {
            this.service = SpaceSkyService.standard();
            this.world = world;
            service.boot(Optional.empty(), new TickStamp(0));
            service.applyContent(contents, PIN, states, discoveries, bindings, new TickStamp(0));
        }

        /** One server tick: the vessel pass every fifth tick, then each observer, then activation. */
        void step(Map<ActorKey, WorldPoint> observers) {
            tick++;
            // The runtime's pass: only the bound ships are read, and only while one is bound or one is tracked.
            if (tick % 5 == 0 && (!service.boundVessels().isEmpty() || service.trackingVessels())) {
                Map<ShipKey, VesselPose> poses = new HashMap<>();
                shipPose.filter(pose -> service.boundVessels().contains(SHIP)).ifPresent(pose -> poses.put(SHIP, pose));
                service.trackVessels(poses, new TickStamp(tick));
            }
            for (Map.Entry<ActorKey, WorldPoint> observer : observers.entrySet()) {
                service.observe(observer.getKey(), observer.getValue(), new TickStamp(tick),
                        Optional.empty()).ifPresent(sky -> sent
                        .computeIfAbsent(observer.getKey(), unused -> new ArrayList<>())
                        .add(new Sent(tick, observer.getValue(), sky, realized())));
            }
            service.contentTick(new TickStamp(tick), world, List.copyOf(observers.values()));
        }

        void step(ActorKey who, WorldPoint at) {
            step(Map.of(who, at));
        }

        void run(int ticks, Map<ActorKey, WorldPoint> observers) {
            for (int i = 0; i < ticks; i++) {
                step(observers);
            }
        }

        Set<CelestialKey> realized() {
            return service.activity().map(snapshot -> snapshot.entries().stream()
                    .filter(ActivationSnapshot.EntryView::realized).map(ActivationSnapshot.EntryView::key)
                    .collect(Collectors.toSet())).orElse(Set.of());
        }

        List<Sent> of(ActorKey who) {
            return sent.getOrDefault(who, List.of());
        }

        /** What the client of {@code who} holds now: the last sky it was sent. */
        Optional<SkyProjection> holds(ActorKey who) {
            List<Sent> all = of(who);
            return all.isEmpty() ? Optional.empty() : Optional.of(all.get(all.size() - 1).sky());
        }

        boolean holdsKey(ActorKey who, CelestialKey key) {
            return holds(who).map(sky -> sky.bodies().stream().anyMatch(body -> body.key().equals(key)))
                    .orElse(false);
        }

        long bytesOf(ActorKey who) {
            long total = 0;
            for (Sent each : of(who)) {
                total += CODEC.encode(each.sky()).length;
            }
            return total;
        }
    }

    private static List<CelestialProjection> entriesOf(SkyProjection sky, CelestialKey key) {
        return sky.bodies().stream().filter(body -> body.key().equals(key)).toList();
    }

    @Nested
    @DisplayName("one key, one entry, from a glyph to real blocks and back, for every class")
    class Transitions {

        private Stage walk(Placed object) {
            Stage stage = new Stage(walkPack());
            if (object.key().equals(CURRENT)) {
                // A hidden anomaly is told to nobody until they enter its field: Alice does, and is told from then on.
                stage.step(ALICE, object.centre());
                assertTrue(stage.holdsKey(ALICE, CURRENT), "entering the field is a discovery, told at once");
            } else if (object.key().equals(HARNESS)) {
                assertEquals(VesselRegistry.Bind.BOUND, stage.service.bindVessel(HARNESS, SHIP));
                stage.shipPose = Optional.of(new VesselPose(object.centre(), object.radius()));
                stage.service.trackVessels(Map.of(SHIP, stage.shipPose.orElseThrow()), new TickStamp(0));
            }
            for (int distance = 9_000; distance >= 0; distance -= 10) {
                stage.step(ALICE, object.distantBy(distance));
            }
            int dwell = 0;
            while (dwell++ < 6_000 && !arrived(stage, object)) {
                stage.step(ALICE, object.centre());
            }
            assertTrue(arrived(stage, object), object.key() + " never reached SIMULATED in " + dwell + " ticks");
            stage.run(30, Map.of(ALICE, object.centre()));
            for (int distance = 10; distance <= 9_000; distance += 10) {
                stage.step(ALICE, object.distantBy(distance));
            }
            return stage;
        }

        private boolean arrived(Stage stage, Placed object) {
            return stage.holds(ALICE).map(sky -> entriesOf(sky, object.key()).stream()
                    .anyMatch(entry -> entry.lod() == SpaceLod.SIMULATED)).orElse(false);
        }

        private void assertOneKeyOneEntry(Stage stage, Placed object) {
            List<Stage.Sent> skies = stage.of(ALICE);
            int first = -1;
            int last = -1;
            boolean reachedSimulated = false;
            for (int i = 0; i < skies.size(); i++) {
                Stage.Sent each = skies.get(i);
                Set<CelestialKey> keys = new HashSet<>();
                for (CelestialProjection body : each.sky().bodies()) {
                    assertTrue(keys.add(body.key()), "tick " + each.tick() + ": " + body.key() + " twice in a sky");
                }
                List<CelestialProjection> entries = entriesOf(each.sky(), object.key());
                if (!entries.isEmpty()) {
                    first = first < 0 ? i : first;
                    last = i;
                    SpaceLod level = entries.get(0).lod();
                    double distance = Math.abs(each.at().z() - object.centre().z());
                    if (level == SpaceLod.SIMULATED) {
                        reachedSimulated = true;
                        // Only an anomaly is SIMULATED by being inside it; a vessel's hull is the world's to
                        // draw within the same range as a block-built object's.
                        double within = object.key().equals(CURRENT) ? object.radius()
                                : SIMULATED_METRES + object.radius();
                        assertTrue(distance <= within, object.key() + " is SIMULATED at " + distance + " m, tick "
                                + each.tick());
                        if (object.blockBuilt()) {
                            assertTrue(each.realized().contains(object.key()),
                                    object.key() + " told SIMULATED at tick " + each.tick() + " before it was built");
                        }
                    }
                }
            }
            assertTrue(first >= 0, object.key() + " was never told");
            for (int i = first; i <= last; i++) {
                assertFalse(entriesOf(skies.get(i).sky(), object.key()).isEmpty(),
                        object.key() + " is missing from the sky sent at tick " + skies.get(i).tick()
                                + ", between two that had it: a gap");
            }
            assertEquals(skies.size() - 1, last, "it is still told at 9 km on the way out");
            assertTrue(reachedSimulated, object.key() + " never became SIMULATED");
            assertNotEquals(Optional.of(SpaceLod.SIMULATED), entriesOf(skies.get(last).sky(), object.key()).stream()
                    .map(CelestialProjection::lod).findFirst(), "back out, it is a glyph again");
        }

        @Test
        @DisplayName("an asteroid: one entry under one key from 9 km to 0 m and back, simulated only when built")
        void asteroid() {
            Stage stage = walk(ROCK_AT);
            assertOneKeyOneEntry(stage, ROCK_AT);
            assertBuiltOnce(stage, ROCK_AT);
        }

        @Test
        @DisplayName("a station: one entry under one key from 9 km to 0 m and back, simulated only when built")
        void station() {
            Stage stage = walk(STATION_AT);
            assertOneKeyOneEntry(stage, STATION_AT);
            assertBuiltOnce(stage, STATION_AT);
        }

        @Test
        @DisplayName("a wreck: one entry under one key from 9 km to 0 m and back, simulated only when built")
        void wreck() {
            Stage stage = walk(WRECK_AT);
            assertOneKeyOneEntry(stage, WRECK_AT);
            assertBuiltOnce(stage, WRECK_AT);
        }

        @Test
        @DisplayName("a discovered anomaly: one entry under one key from 9 km to its heart and back")
        void anomaly() {
            Stage stage = walk(CURRENT_AT);
            assertOneKeyOneEntry(stage, CURRENT_AT);
            assertEquals(0, stage.world.writes, "an anomaly is not blocks, and nothing was built for it");
        }

        @Test
        @DisplayName("a bound vessel: one entry under one key from 9 km to 0 m and back, and nothing built for it")
        void vessel() {
            Stage stage = walk(HARNESS_AT);
            assertOneKeyOneEntry(stage, HARNESS_AT);
            assertEquals(0, stage.world.writes, "a vessel is a ship that exists, not blocks the service places");
        }

        /** Every block was placed once, and a second visit to the finished object places none. */
        private void assertBuiltOnce(Stage stage, Placed object) {
            int blocks = stage.world.blocks.size();
            assertTrue(blocks > 0, "something was built");
            assertEquals(blocks, stage.world.writes, "each block was written exactly once");
            for (int distance = 9_000; distance >= 0; distance -= 100) {
                stage.step(ALICE, object.distantBy(distance));
            }
            stage.run(60, Map.of(ALICE, object.centre()));
            assertEquals(blocks, stage.world.writes, "visiting it again built nothing");
        }
    }

    @Nested
    @DisplayName("a reconnect and a restart")
    class Lifecycle {

        private static final double OUTSIDE = 300;

        private Stage withCurrentAndBob(boolean aliceThere) {
            Stage stage = new Stage(walkPack());
            for (int i = 0; i < 20; i++) {
                Map<ActorKey, WorldPoint> observers = new HashMap<>();
                observers.put(BOB, CURRENT_AT.distantBy(OUTSIDE));
                if (aliceThere) {
                    observers.put(ALICE, CURRENT_AT.centre());
                }
                stage.step(observers);
            }
            return stage;
        }

        @Test
        @DisplayName("Alice discovers, leaves and comes back: her first sky has the anomaly, once, and Bob's skies are "
                + "exactly what they would have been had she never existed")
        void reconnect() {
            Stage with = withCurrentAndBob(true);
            Stage without = withCurrentAndBob(false);
            assertTrue(with.holdsKey(ALICE, CURRENT));
            with.service.leave(ALICE, new TickStamp(with.tick));
            int before = with.of(ALICE).size();
            with.step(ALICE, CURRENT_AT.distantBy(OUTSIDE));
            assertEquals(before + 1, with.of(ALICE).size(), "a reconnect is a full sky at the first send");
            assertEquals(1, entriesOf(with.of(ALICE).get(before).sky(), CURRENT).size());
            with.run(30, Map.of(ALICE, CURRENT_AT.distantBy(OUTSIDE), BOB, CURRENT_AT.distantBy(OUTSIDE)));
            without.run(30, Map.of(BOB, CURRENT_AT.distantBy(OUTSIDE)));
            assertFalse(with.holdsKey(BOB, CURRENT), "Bob was never in the field");
            assertEquals(skiesOf(without, BOB), skiesOf(with, BOB));
        }

        private List<List<CelestialProjection>> skiesOf(Stage stage, ActorKey who) {
            return stage.of(who).stream().map(each -> each.sky().bodies()).toList();
        }

        @Test
        @DisplayName("a restart that keeps the three lists tells Alice at once and still not Bob, tracks the vessel "
                + "from its next pose, sends nothing twice, and does not build the station again")
        void restart() {
            Stage first = new Stage(walkPack());
            first.shipPose = Optional.of(new VesselPose(HARNESS_AT.centre(), HARNESS_AT.radius()));
            assertEquals(VesselRegistry.Bind.BOUND, first.service.bindVessel(HARNESS, SHIP));
            Map<ActorKey, WorldPoint> beside = Map.of(ALICE, STATION_AT.distantBy(150));
            first.run(1_500, beside);
            assertTrue(first.realized().contains(STATION), "the station was built before the restart");
            first.step(ALICE, CURRENT_AT.centre());
            assertEquals(1, first.service.discoverySnapshot().size());
            int blocks = first.world.blocks.size();
            int writes = first.world.writes;

            Stage second = new Stage(walkPack(), first.world, first.service.stateSnapshot(),
                    first.service.discoverySnapshot(), first.service.vesselBindingSnapshot());
            assertEquals(Set.of(SHIP), second.service.boundVessels());
            assertTrue(second.service.vesselStatus().stream().anyMatch(line -> line.vessel().equals(HARNESS)
                    && line.ship().equals(Optional.of(SHIP)) && line.pose().isEmpty()),
                    "bound and declared, and not resolved until its ship is read again");
            second.shipPose = first.shipPose;
            second.service.trackVessels(Map.of(SHIP, second.shipPose.orElseThrow()), new TickStamp(0));
            assertTrue(second.service.trackingVessels(), "tracked on the first pose read after the restart");
            second.step(Map.of(ALICE, CURRENT_AT.distantBy(OUTSIDE), BOB, CURRENT_AT.distantBy(OUTSIDE)));
            assertTrue(second.holdsKey(ALICE, CURRENT), "told at once");
            assertFalse(second.holdsKey(BOB, CURRENT), "Bob was not in the field before, and is not now");
            int sentToAlice = second.of(ALICE).size();
            second.run((int) SkyProjector.MIN_RESEND_GAP_TICKS - 1,
                    Map.of(ALICE, CURRENT_AT.distantBy(OUTSIDE), BOB, CURRENT_AT.distantBy(OUTSIDE)));
            assertEquals(sentToAlice, second.of(ALICE).size(),
                    "restoring the ledger is not a second discovery: no urgent duplicate inside the resend gap");
            second.run(60, Map.of(ALICE, CURRENT_AT.distantBy(OUTSIDE), BOB, CURRENT_AT.distantBy(OUTSIDE)));
            List<Stage.Sent> toAlice = second.of(ALICE);
            for (int i = 1; i < toAlice.size(); i++) {
                assertTrue(toAlice.get(i).tick() - toAlice.get(i - 1).tick() >= SkyProjector.MIN_RESEND_GAP_TICKS,
                        "two skies to Alice " + (toAlice.get(i).tick() - toAlice.get(i - 1).tick()) + " ticks apart");
            }
            second.run(15, Map.of(ALICE, HARNESS_AT.distantBy(3_000)));
            assertTrue(second.holdsKey(ALICE, HARNESS), "the vessel is tracked on the next pose");
            second.run(400, Map.of(ALICE, STATION_AT.distantBy(150)));
            assertEquals(writes, second.world.writes, "the station that was built is not built again");
            assertEquals(blocks, second.world.blocks.size());
        }
    }

    @Nested
    @DisplayName("two observers in a crowded belt")
    class Crowd {

        private static final ContentTuning TUNING = ContentTuning.none();

        private ContentContents belt() {
            CelestialKey region = new CelestialKey("voidcraft", "belt");
            return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                    List.of(new ContentType(ROCK_TYPE, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                            OptionalLong.empty()),
                            new ContentType(ION_TYPE, ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT,
                                    RANGE, OptionalLong.empty())),
                    List.of(new DiscRegion(region, 150_000, 0, 3_000)),
                    List.of(new Distribution(new CelestialKey("voidcraft", "belt_rocks"), region, ROCK_TYPE, 500, 2,
                            11L)),
                    List.of(new CuratedObject(CURRENT, ION_TYPE, 150_000, 128, 0, 96)), TUNING,
                    ContentLimits.standard(), List.of(new VesselDeclaration(HARNESS, SkyAppearance.VESSEL_HULL)));
        }

        @Test
        @DisplayName("Alice and Bob fly through it at 100 m/s for 2,400 ticks, enter the anomaly's field together, "
                + "and each stays inside two bursts plus the rate plus a burst a discovery; neither is sent the "
                + "other's discovery")
        void byteBudget() {
            Stage stage = new Stage(belt());
            assertEquals(VesselRegistry.Bind.BOUND, stage.service.bindVessel(HARNESS, SHIP));
            stage.shipPose = Optional.of(new VesselPose(new WorldPoint(150_500.5, 128.5, 200.5), 6.0));
            long ticks = 2_400;
            boolean aliceHeard = false;
            boolean bobHeardBeforeEntering = false;
            for (long t = 0; t < ticks; t++) {
                double x = 144_000 + t * 5.0;
                // Bob flies the same line, 2 km to one side of the field until tick 1,200, then crosses into it.
                double bobZ = t < 1_200 ? 2_000.5 : 0.5;
                stage.step(Map.of(ALICE, new WorldPoint(x, 128.5, 0.5), BOB, new WorldPoint(x, 128.5, bobZ)));
                if (t < 1_200) {
                    bobHeardBeforeEntering |= stage.holdsKey(BOB, CURRENT);
                }
                aliceHeard |= stage.holdsKey(ALICE, CURRENT);
            }
            assertTrue(aliceHeard, "Alice passed through the field and was told");
            assertFalse(bobHeardBeforeEntering, "Bob was 2 km from the field and was never told of it");
            for (ActorKey who : List.of(ALICE, BOB)) {
                double bound = 2 * SkyProjector.BURST_BYTES + SkyProjector.SKY_BYTES_PER_TICK * ticks
                        + 1 * SkyProjector.BURST_BYTES;
                assertTrue(stage.of(who).size() >= 4, "it did send, " + stage.of(who).size());
                assertTrue(stage.bytesOf(who) <= bound, who + ": " + stage.bytesOf(who) + " bytes against " + bound);
            }
        }
    }

    @Nested
    @DisplayName("a ship that goes away")
    class ShipGoesAway {

        @Test
        @DisplayName("its pose stops arriving, comes back, is unbound and is rebound: the entry follows, the binding "
                + "survives its pose's absence, and nothing throws")
        void presenceFollowsTheShip() {
            Stage stage = new Stage(walkPack());
            WorldPoint observer = HARNESS_AT.distantBy(3_000);
            Map<ActorKey, WorldPoint> at = Map.of(ALICE, observer);
            stage.shipPose = Optional.of(new VesselPose(HARNESS_AT.centre(), HARNESS_AT.radius()));
            assertEquals(VesselRegistry.Bind.BOUND, stage.service.bindVessel(HARNESS, SHIP));
            stage.run(30, at);
            assertTrue(stage.holdsKey(ALICE, HARNESS));

            stage.shipPose = Optional.empty();
            stage.run(30, at);
            assertFalse(stage.holdsKey(ALICE, HARNESS), "an unloaded ship is not told");
            assertEquals(Set.of(SHIP), stage.service.boundVessels(), "the binding survives the pose's absence");
            assertTrue(stage.service.vesselStatus().stream().anyMatch(line -> line.vessel().equals(HARNESS)
                    && line.declared() && line.ship().equals(Optional.of(SHIP)) && line.pose().isEmpty()));

            stage.shipPose = Optional.of(new VesselPose(HARNESS_AT.centre(), HARNESS_AT.radius()));
            stage.run(30, at);
            assertTrue(stage.holdsKey(ALICE, HARNESS), "it is told again when the ship is");

            assertTrue(stage.service.unbindVessel(HARNESS));
            stage.run(30, at);
            assertFalse(stage.holdsKey(ALICE, HARNESS), "an unbound vessel is not told, though its ship is there");

            assertEquals(VesselRegistry.Bind.BOUND, stage.service.bindVessel(HARNESS, SHIP));
            stage.run(30, at);
            assertTrue(stage.holdsKey(ALICE, HARNESS), "rebound, it is back");
        }
    }
}
