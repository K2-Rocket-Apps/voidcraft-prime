package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.domain.content.ActivationSnapshot;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.content.ActivationCause;
import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.content.ActivationState;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D6 and D7 through the service that composes them: what each observer is told while objects are
 * activated, built, released and restored, over a world held in a map.
 */
class SpaceSkyServiceActivationTest {

    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey FIRST = new CelestialKey("voidcraft", "first_rock");
    private static final CelestialKey SECOND = new CelestialKey("voidcraft", "second_rock");
    private static final ActorKey NEAR = new ActorKey(11);
    private static final ActorKey FAR = new ActorKey(12);
    private static final SpaceSkyService.ObjectsPin PIN =
            new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1, true);

    /** The ticks that take an observer past the release grace and the lifespan of the last ticket. */
    private static final int AFTER_THE_GRACE =
            ActivationPolicy.GRACE_TICKS + ActivationPolicy.TICKET_LIFESPAN_TICKS + 20;

    private SpaceSkyService service;
    private RecordingRealizationWorld world;
    private long tick;

    private static ContentContents pack(ContentLimits limits, CuratedObject... curated) {
        return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                List.of(new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                        OptionalLong.empty())),
                List.of(), List.of(), List.of(curated), ContentTuning.none(), limits);
    }

    private static CuratedObject first() {
        return new CuratedObject(FIRST, ROCK, 150_300, 128, -200, 12);
    }

    private static CuratedObject second() {
        return new CuratedObject(SECOND, ROCK, 152_300, 128, -200, 12);
    }

    private static WorldPoint beside(CuratedObject object, double metresFromEdge) {
        return new WorldPoint(object.x() + object.radiusMetres() + metresFromEdge + 0.5, object.y() + 0.5,
                object.z() + 0.5);
    }

    private static ContentLimits capOf(int maxActive) {
        ContentLimits base = ContentLimits.standard();
        return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(), base.maxCurated(),
                base.maxAddressableObjects(), base.projectedPerObserver(), base.plannedCellCache(),
                base.cellsPerQuery(), maxActive, base.realizationBlocksPerTick(), base.activationRangeMetres(),
                base.ticketedChunks(), base.durableStateRecords(), 32, 20_000);
    }

    @BeforeEach
    void setUp() {
        service = SpaceSkyService.standard();
        service.boot(Optional.empty(), new TickStamp(0));
        world = new RecordingRealizationWorld();
        tick = 1;
    }

    /** What an observer was last sent, and everything they were sent, across a stretch of ticks. */
    private static final class Feed {

        final List<SkyProjection> received = new ArrayList<>();

        Optional<CelestialProjection> latest(CelestialKey key) {
            for (int i = received.size() - 1; i >= 0; i--) {
                Optional<CelestialProjection> found = received.get(i).bodies().stream()
                        .filter(body -> body.key().equals(key)).findFirst();
                if (found.isPresent() || received.get(i).bodies().stream().anyMatch(b -> b.key().equals(key))) {
                    return found;
                }
            }
            return Optional.empty();
        }

        Optional<SpaceLod> latestLod(CelestialKey key) {
            if (received.isEmpty()) {
                return Optional.empty();
            }
            return received.get(received.size() - 1).bodies().stream().filter(body -> body.key().equals(key))
                    .map(CelestialProjection::lod).findFirst();
        }
    }

    private void run(int ticks, Map<ActorKey, WorldPoint> observers, Map<ActorKey, Feed> feeds) {
        for (int i = 0; i < ticks; i++) {
            tick++;
            for (Map.Entry<ActorKey, WorldPoint> observer : observers.entrySet()) {
                service.observe(observer.getKey(), observer.getValue(), new TickStamp(tick), Optional.empty())
                        .ifPresent(sky -> feeds.get(observer.getKey()).received.add(sky));
            }
            service.contentTick(new TickStamp(tick), world, List.copyOf(observers.values()));
        }
    }

    private Optional<ActivationSnapshot.EntryView> entry(CelestialKey key) {
        return service.activity().orElseThrow().entries().stream().filter(view -> view.key().equals(key))
                .findFirst();
    }

    @Nested
    @DisplayName("what each observer is told")
    class Told {

        @Test
        @DisplayName("SIMULATED reaches the observer standing at the rock once its blocks are in, never before, "
                + "and never an observer who is far from it")
        void simulatedOnlyForTheNearObserverAndOnlyOnceBuilt() {
            service.applyContent(pack(ContentLimits.standard(), first()), PIN, List.of(), List.of(), List.of(),
                    new TickStamp(0));
            Feed near = new Feed();
            Feed far = new Feed();
            Map<ActorKey, Feed> feeds = Map.of(NEAR, near, FAR, far);
            Map<ActorKey, WorldPoint> observers = Map.of(NEAR, beside(first(), 100), FAR,
                    new WorldPoint(150_300.5, 128.5, 3_000.5));
            for (int i = 0; i < 400; i++) {
                run(1, observers, feeds);
                boolean built = entry(FIRST).map(ActivationSnapshot.EntryView::realized).orElse(false);
                for (CelestialProjection body : near.received.get(near.received.size() - 1).bodies()) {
                    if (body.lod() == SpaceLod.SIMULATED) {
                        assertTrue(built, "told SIMULATED at tick " + tick + " before the blocks were all placed");
                    }
                }
            }
            assertEquals(Optional.of(SpaceLod.SIMULATED), near.latestLod(FIRST));
            assertTrue(far.latestLod(FIRST).isPresent(), "the far observer still sees the rock");
            assertNotEquals(Optional.of(SpaceLod.SIMULATED), far.latestLod(FIRST));
            assertTrue(far.received.stream().flatMap(sky -> sky.bodies().stream())
                    .noneMatch(body -> body.lod() == SpaceLod.SIMULATED));
            assertTrue(near.received.stream().flatMap(sky -> sky.bodies().stream())
                    .anyMatch(body -> body.lod() == SpaceLod.NEAR_FIELD && body.key().equals(FIRST)),
                    "it was a glyph first");
        }

        @Test
        @DisplayName("an observer standing still is told promptly: within a refresh gap of the last block, not at "
                + "the next two-second refresh")
        void toldPromptly() {
            service.applyContent(pack(ContentLimits.standard(), first()), PIN, List.of(), List.of(), List.of(),
                    new TickStamp(0));
            Feed feed = new Feed();
            Map<ActorKey, Feed> feeds = Map.of(NEAR, feed);
            Map<ActorKey, WorldPoint> at = Map.of(NEAR, beside(first(), 100));
            long builtAt = -1;
            for (int i = 0; i < 300 && builtAt < 0; i++) {
                run(1, at, feeds);
                if (entry(FIRST).map(ActivationSnapshot.EntryView::realized).orElse(false)) {
                    builtAt = tick;
                }
            }
            assertTrue(builtAt > 0, "the rock was never finished");
            assertNotEquals(Optional.of(SpaceLod.SIMULATED), feed.latestLod(FIRST), "not told before it was built");
            long toldAt = -1;
            for (int i = 0; i < 60 && toldAt < 0; i++) {
                run(1, at, feeds);
                if (feed.latestLod(FIRST).equals(Optional.of(SpaceLod.SIMULATED))) {
                    toldAt = tick;
                }
            }
            assertTrue(toldAt > 0, "never told");
            long gap = toldAt - builtAt;
            assertTrue(gap <= SkyProjector.MIN_RESEND_GAP_TICKS + 1, "told " + gap + " ticks after the last block");
        }

        @Test
        @DisplayName("approach, retreat past the grace and return: one key throughout, the glyph comes back and "
                + "goes again, and the rock is built exactly once")
        void identityThroughApproachAndRetreat() {
            service.applyContent(pack(ContentLimits.standard(), first()), PIN, List.of(), List.of(), List.of(),
                    new TickStamp(0));
            Feed feed = new Feed();
            Map<ActorKey, Feed> feeds = Map.of(NEAR, feed);
            Map<ActorKey, WorldPoint> at = new java.util.HashMap<>(Map.of(NEAR, beside(first(), 100)));
            run(300, at, feeds);
            assertEquals(Optional.of(SpaceLod.SIMULATED), feed.latestLod(FIRST));
            int blocks = world.blocks.size();
            int writes = world.writes;
            assertEquals(blocks, writes);

            at.put(NEAR, beside(first(), 2_000));
            run(400, at, feeds);
            assertEquals(Optional.empty().isPresent(), entry(FIRST).isPresent(), "released");
            assertTrue(feed.latestLod(FIRST).isPresent());
            assertNotEquals(Optional.of(SpaceLod.SIMULATED), feed.latestLod(FIRST), "the glyph is back");

            at.put(NEAR, beside(first(), 100));
            run(300, at, feeds);
            assertEquals(Optional.of(SpaceLod.SIMULATED), feed.latestLod(FIRST));
            assertEquals(writes, world.writes, "nothing was built a second time");
            assertEquals(blocks, world.blocks.size());
            assertEquals(1, service.stateSnapshot().size());
            assertEquals(FIRST, service.stateSnapshot().get(0).key());
        }
    }

    @Nested
    @DisplayName("a restart")
    class Restart {

        @Test
        @DisplayName("a service restored from the state a first one wrote keeps the object: SIMULATED again, the "
                + "same key and radius, no block written, and no second record")
        void restoredObjectIsNotBuiltAgain() {
            service.applyContent(pack(ContentLimits.standard(), first()), PIN, List.of(), List.of(), List.of(),
                    new TickStamp(0));
            Map<ActorKey, Feed> feeds = Map.of(NEAR, new Feed());
            run(300, Map.of(NEAR, beside(first(), 100)), feeds);
            long versionAfterBuild = service.stateVersion();
            List<ObjectState> saved = service.stateSnapshot();
            assertEquals(1, saved.size());
            assertTrue(saved.get(0).realized());
            int blocks = world.blocks.size();
            int writes = world.writes;

            SpaceSkyService reborn = SpaceSkyService.standard();
            reborn.boot(Optional.empty(), new TickStamp(0));
            reborn.applyContent(pack(ContentLimits.standard(), first()), PIN, saved, List.of(), List.of(),
                    new TickStamp(0));
            service = reborn;
            Feed feed = new Feed();
            run(300, Map.of(NEAR, beside(first(), 100)), Map.of(NEAR, feed));
            assertEquals(Optional.of(SpaceLod.SIMULATED), feed.latestLod(FIRST));
            assertEquals(writes, world.writes, "verification wrote nothing on an intact world");
            assertEquals(blocks, world.blocks.size());
            assertEquals(saved, reborn.stateSnapshot(), "the state is exactly what it was");
            assertTrue(versionAfterBuild > 0);
        }

        @Test
        @DisplayName("state for a generation this build lacks is kept in the snapshot, reported, and never applied")
        void unappliedGenerationIsKept() {
            ObjectState future = new ObjectState(new CelestialKey("voidcraft", "rocks/g99/1.1.0"), true, false, 10, 3L,
                    0, 100, 0);
            service.applyContent(pack(ContentLimits.standard(), first()), new SpaceSkyService.ObjectsPin(7L, 0, true),
                    List.of(future), List.of(), List.of(), new TickStamp(0));
            run(300, Map.of(NEAR, beside(first(), 100)), Map.of(NEAR, new Feed()));
            assertEquals(ActivationState.ACTIVE, entry(FIRST).orElseThrow().state(),
                    "curated content continues when procedural placement is off");
            List<ObjectState> snapshot = service.stateSnapshot();
            assertEquals(2, snapshot.size());
            assertTrue(snapshot.contains(future));
            assertEquals(1, service.activity().orElseThrow().unappliedGenerations());
        }
    }

    @Nested
    @DisplayName("caps and reloads")
    class Caps {

        @Test
        @DisplayName("a reload that lowers the active cap evicts the object nobody protects and keeps the one a "
                + "player is at")
        void reloadLowersTheCap() {
            service.applyContent(pack(ContentLimits.standard(), first(), second()), PIN, List.of(), List.of(),
                    List.of(), new TickStamp(0));
            Map<ActorKey, WorldPoint> at = new java.util.HashMap<>(Map.of(NEAR, beside(first(), 100), FAR,
                    beside(second(), 100)));
            Map<ActorKey, Feed> feeds = Map.of(NEAR, new Feed(), FAR, new Feed());
            run(100, at, feeds);
            assertEquals(ActivationState.ACTIVE, entry(FIRST).orElseThrow().state());
            assertEquals(ActivationState.ACTIVE, entry(SECOND).orElseThrow().state());
            at.put(FAR, beside(second(), 230));
            run(20, at, feeds);
            assertEquals(ActivationCause.HYSTERESIS, entry(SECOND).orElseThrow().cause());
            ContentContents lowered = pack(capOf(1), first(), second());
            SpaceSkyService.ContentReport report = service.reloadContent(lowered, lowered, 0, new TickStamp(tick));
            assertTrue(report.applied());
            run(20, at, feeds);
            assertEquals(ActivationState.ACTIVE, entry(FIRST).orElseThrow().state(), "protected, so it stays");
            assertTrue(entry(SECOND).isEmpty(), "unprotected, so it was evicted");
            assertTrue(service.drainActivationEvents().stream().anyMatch(event -> event.isEviction()
                    && event.key().equals(SECOND)));
        }
    }

    @Nested
    @DisplayName("unload and reload, repeated (Issue #38 slice 4)")
    class Churn {

        private long renewalCalls() {
            return world.renewals.values().stream().mapToLong(Integer::longValue).sum();
        }

        @Test
        @DisplayName("fifty approaches and departures leave nothing held or ticketed after each, the one record "
                + "the first approach made, and not one block written after the first build")
        void approachAndLeaveFiftyTimes() {
            service.applyContent(pack(ContentLimits.standard(), first(), second()), PIN, List.of(), List.of(),
                    List.of(), new TickStamp(0));
            WorldPoint near = beside(first(), 20);
            WorldPoint away = new WorldPoint(0.5, 128.5, 0.5);
            int writesAfterFirstBuild = -1;
            for (int cycle = 1; cycle <= 50; cycle++) {
                run(40, Map.of(NEAR, near), Map.of(NEAR, new Feed()));
                assertEquals(1, service.activity().orElseThrow().held(), "cycle " + cycle + ": held while near");
                // Past the grace, in the far place: everything is released and the tickets stop being asked for.
                run(AFTER_THE_GRACE, Map.of(NEAR, away), Map.of(NEAR, new Feed()));
                long before = renewalCalls();
                run(10, Map.of(NEAR, away), Map.of(NEAR, new Feed()));
                ActivationSnapshot snapshot = service.activity().orElseThrow();
                assertEquals(0, snapshot.held(), "cycle " + cycle + ": nothing is held after leaving");
                assertEquals(0, snapshot.ticketedChunks(), "cycle " + cycle + ": no chunk is still kept");
                assertEquals(before, renewalCalls(), "cycle " + cycle + ": no ticket is asked for any more");
                assertEquals(1, service.stateSnapshot().size(), "cycle " + cycle + ": the one record");
                assertTrue(service.stateSnapshot().get(0).realized(), "cycle " + cycle + ": and it is realized");
                if (writesAfterFirstBuild < 0) {
                    writesAfterFirstBuild = world.writes;
                    assertTrue(writesAfterFirstBuild > 0, "the first approach built the rock");
                }
                assertEquals(writesAfterFirstBuild, world.writes, "cycle " + cycle + ": nothing is built again");
            }
        }
    }

    @Nested
    @DisplayName("what a developer can read")
    class Reading {

        @Test
        @DisplayName("inspecting an object says whether it is held and what its record holds, before and after it "
                + "is built")
        void inspectShowsActivationAndRecord() {
            service.applyContent(pack(ContentLimits.standard(), first()), PIN, List.of(), List.of(), List.of(),
                    new TickStamp(0));
            WorldPoint from = beside(first(), 100);
            List<String> before = service.inspect(FIRST, from, tick);
            assertTrue(before.stream().anyMatch(line -> line.contains("activation: DISTANT")), before.toString());
            assertTrue(before.stream().anyMatch(line -> line.contains("record: none")), before.toString());
            run(300, Map.of(NEAR, from), Map.of(NEAR, new Feed()));
            List<String> after = service.inspect(FIRST, from, tick);
            assertTrue(after.stream().anyMatch(line -> line.contains("activation: ACTIVE (PLAYER_RANGE)")),
                    after.toString());
            assertTrue(after.stream().anyMatch(line -> line.contains("record: realized, built at radius 12 m")),
                    after.toString());
        }

        @Test
        @DisplayName("inspecting a derelict says where its chests are and what each holds, so loot can be found "
                + "without digging for it")
        void inspectNamesTheChests() {
            CelestialKey wreck = new CelestialKey("voidcraft", "wreck");
            ContentContents contents = new ContentContents(List.of(SolSeed.SYSTEM),
                    List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                    List.of(new ContentType(wreck, ContentClass.DERELICT, 16, 26, SkyAppearance.DERELICT_RUST, 6_000,
                            OptionalLong.empty())),
                    List.of(), List.of(), List.of(new CuratedObject(new CelestialKey("voidcraft", "hulk"), wreck,
                            150_000, 150, 250, 22)), ContentTuning.none(), ContentLimits.standard());
            service.applyContent(contents, PIN, List.of(), List.of(), List.of(), new TickStamp(0));
            List<String> lines = service.inspect(new CelestialKey("voidcraft", "hulk"),
                    new WorldPoint(150_000.5, 150.5, 250.5), tick);
            List<String> chests = lines.stream().filter(line -> line.startsWith("  chest at (")).toList();
            assertTrue(chests.size() >= 1 && chests.size() <= 3, lines.toString());
            for (String chest : chests) {
                assertTrue(chest.matches("  chest at \\(-?\\d+, -?\\d+, -?\\d+\\): [2-4] stacks: .+"), chest);
            }
        }

        @Test
        @DisplayName("when space-objects.dat cannot be used no chest is placed and inspect says so, because the "
                + "loot would be new on every boot (review M8)")
        void noLootWhenTheRecordCannotBeKept() {
            CelestialKey wreck = new CelestialKey("voidcraft", "wreck");
            CelestialKey hulk = new CelestialKey("voidcraft", "hulk");
            ContentContents contents = new ContentContents(List.of(SolSeed.SYSTEM),
                    List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                    List.of(new ContentType(wreck, ContentClass.DERELICT, 16, 26, SkyAppearance.DERELICT_RUST, 6_000,
                            OptionalLong.empty())),
                    List.of(), List.of(), List.of(new CuratedObject(hulk, wreck, 150_000, 150, 250, 22)),
                    ContentTuning.none(), ContentLimits.standard());
            service.applyContent(contents, new SpaceSkyService.ObjectsPin(0L, 0, false), List.of(), List.of(),
                    List.of(),
                    new TickStamp(0));
            WorldPoint beside = new WorldPoint(150_000.5 - 22 - 100, 150.5, 250.5);
            run(200, Map.of(NEAR, beside), Map.of(NEAR, new Feed()));
            assertEquals(ActivationState.ACTIVE, entry(hulk).orElseThrow().state());
            assertTrue(world.blocks.size() > 1_000, "the wreck itself is built");
            assertEquals(0, world.chestsPlaced(), "but no chest");
            assertTrue(service.inspect(hulk, beside, tick).stream()
                    .anyMatch(line -> line.startsWith("  chests: none")), "inspect says why");
        }

        @Test
        @DisplayName("the activity report counts what happened and names what is held")
        void activityReport() {
            service.applyContent(pack(ContentLimits.standard(), first()), PIN, List.of(), List.of(), List.of(),
                    new TickStamp(0));
            run(300, Map.of(NEAR, beside(first(), 100)), Map.of(NEAR, new Feed()));
            ActivationSnapshot activity = service.activity().orElseThrow();
            assertEquals(1, activity.held());
            assertEquals(0, activity.deferred());
            assertEquals(1, activity.records());
            assertEquals(1, activity.realized());
            assertEquals(0, activity.modified());
            assertTrue(activity.ticketedChunks() > 0);
            assertTrue(activity.placerTotalPlaced() > 1_000);
            assertTrue(activity.placerMaxPerTick() <= ContentLimits.standard().realizationBlocksPerTick());
            assertEquals(1L, activity.counters().get(ActivationCause.PLAYER_RANGE));
        }
    }

    @Nested
    @DisplayName("the modified bit and the audit")
    class Touch {

        @Test
        @DisplayName("a block touched inside a realized object marks it, the version moves once, and the audit "
                + "finds every block of an intact object")
        void touchAndAudit() {
            service.applyContent(pack(ContentLimits.standard(), first()), PIN, List.of(), List.of(), List.of(),
                    new TickStamp(0));
            run(300, Map.of(NEAR, beside(first(), 100)), Map.of(NEAR, new Feed()));
            long version = service.stateVersion();
            assertFalse(service.stateSnapshot().get(0).modified());
            assertEquals(List.of(FIRST), service.touchBlock(150_300, 128, -200));
            assertEquals(version + 1, service.stateVersion());
            assertEquals(List.of(), service.touchBlock(150_300, 128, -200));
            assertTrue(service.stateSnapshot().get(0).modified());
            assertEquals(List.of(), service.touchBlock(150_300 + 500, 128, -200));

            SpaceSkyService.AuditReport report = service.audit(FIRST, world, 10_000_000L);
            assertTrue(report.found(), report.note());
            assertTrue(report.audit().orElseThrow().expected() > 1_000);
            assertEquals(0, report.audit().orElseThrow().missing());
            assertEquals(report.audit().orElseThrow().expected(), report.audit().orElseThrow().present());
            assertFalse(service.audit(new CelestialKey("voidcraft", "nope"), world, 1_000L).found());
            assertTrue(service.audit(FIRST, world, 10L).audit().orElseThrow().refused());

            world.holdsTheBand = false;
            SpaceSkyService.AuditReport unheld = service.audit(FIRST, world, 10_000_000L);
            assertTrue(unheld.found());
            assertTrue(unheld.note().contains("cannot hold"), unheld.note());
            assertTrue(unheld.audit().isEmpty(), "no count of missing blocks that names the wrong problem");
        }

        @Test
        @DisplayName("a block touched in an object does not make the server send every observer their sky again: "
                + "nothing in a sky changes (review M5)")
        void aTouchDoesNotResendSkies() {
            service.applyContent(pack(ContentLimits.standard(), first()), PIN, List.of(), List.of(), List.of(),
                    new TickStamp(0));
            Feed feed = new Feed();
            Map<ActorKey, Feed> feeds = Map.of(NEAR, feed);
            Map<ActorKey, WorldPoint> at = Map.of(NEAR, beside(first(), 100));
            run(300, at, feeds);
            assertEquals(Optional.of(SpaceLod.SIMULATED), feed.latestLod(FIRST));
            // The sky is refreshed on a timer: two equal windows, the second with a touch in it, send the same.
            int before = feed.received.size();
            run((int) SpaceSkyService.REFRESH_INTERVAL_TICKS * 2, at, feeds);
            int quiet = feed.received.size() - before;
            before = feed.received.size();
            assertEquals(List.of(FIRST), service.touchBlock(150_300, 128, -200));
            run((int) SpaceSkyService.REFRESH_INTERVAL_TICKS * 2, at, feeds);
            assertEquals(quiet, feed.received.size() - before, "no sky was sent for the touch");
        }

        @Test
        @DisplayName("a record below its class's minimum (the type was edited to another class) is refused when "
                + "something is near, said by the audit, and breaks nothing: the tick still runs (review I1)")
        void anUnbuildableRecord() {
            CuratedObject big = new CuratedObject(FIRST, ROCK, 150_300, 128, -200, 20);
            ContentContents edited = new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH),
                    Map.of(), List.of(new ContentType(ROCK, ContentClass.STATION, 16, 40, SkyAppearance.ROCK_DARK,
                            4_000, OptionalLong.empty())),
                    List.of(), List.of(), List.of(big), ContentTuning.none(), ContentLimits.standard());
            service.applyContent(edited, PIN, List.of(new ObjectState(FIRST, true, false, 6, 5L, 150_300, 128, -200)),
                    List.of(), List.of(),
                    new TickStamp(0));
            run(60, Map.of(NEAR, beside(big, 100)), Map.of(NEAR, new Feed()));

            assertEquals(ActivationState.DEFERRED, entry(FIRST).orElseThrow().state());
            assertEquals(ActivationCause.ADMISSION_REFUSED, entry(FIRST).orElseThrow().cause());
            SpaceSkyService.AuditReport report = service.audit(FIRST, world, 1_000_000L);
            assertTrue(report.found());
            assertTrue(report.audit().isEmpty());
            assertTrue(report.note().contains("cannot be built"), report.note());
            assertTrue(service.inspect(FIRST, beside(big, 100), tick).stream()
                    .anyMatch(line -> line.contains("activation: DEFERRED (ADMISSION_REFUSED)")));
        }
    }
}
