package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.content.structure.Blueprints;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ActivationCause;
import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.content.ActivationState;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.SpaceMaterial;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D6 and D7: activation is per object, with hysteresis and a grace, and protection beats the cap;
 * realization is held by renewed tickets and built through the placer; and what is remembered is exactly
 * enough to resume, verify and never duplicate.
 */
class ActivationManagerTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey WRECK = new CelestialKey("voidcraft", "wreck");
    private static final CelestialKey ION = new CelestialKey("voidcraft", "ion_current");

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static WorldPoint pt(double x, double z) {
        return new WorldPoint(x, 100.5, z);
    }

    /** A point on the x axis, level with objects centred at z = 0. */
    private static WorldPoint at(double x) {
        return pt(x + 0.5, 0.5);
    }

    private static ContentLimits limits(int maxActive, int blocksPerTick, int ticketedChunks, int records) {
        ContentLimits base = ContentLimits.standard();
        return new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(), base.maxCurated(),
                base.maxAddressableObjects(), base.projectedPerObserver(), base.plannedCellCache(),
                base.cellsPerQuery(), maxActive, blocksPerTick, base.activationRangeMetres(), ticketedChunks, records,
                base.maxVessels(), base.nakedEyeRangeMetres());
    }

    private static ContentCatalog catalog(ContentLimits limits) {
        return catalog(limits, ContentClass.ASTEROID, 1);
    }

    /** A catalog whose "rock" type has been edited to another class, as an operator can. */
    private static ContentCatalog catalog(ContentLimits limits, ContentClass rockClass, long rockMinimumRadius) {
        return catalog(limits, rockClass, rockMinimumRadius, SlabBand.G1);
    }

    private static ContentCatalog catalog(ContentLimits limits, ContentClass rockClass, long rockMinimumRadius,
            SlabBand band) {
        ContentContents contents = new ContentContents(List.of(), List.of(), Map.of(), List.of(
                new ContentType(ROCK, rockClass, rockMinimumRadius, 40, SkyAppearance.ROCK_DARK, 4_000,
                        OptionalLong.empty()),
                new ContentType(WRECK, ContentClass.DERELICT, 16, 26, SkyAppearance.DERELICT_RUST, 6_000,
                        OptionalLong.empty()),
                new ContentType(ION, ContentClass.ANOMALY, 96, 96, SkyAppearance.ION_CURRENT, 8_000,
                        OptionalLong.empty())),
                List.of(), List.of(), List.of(), ContentTuning.none(), limits);
        ContentCatalog.Admission admission = ContentCatalog.admit(contents, LAYOUT, band);
        assertEquals(List.of(), admission.refusals());
        return admission.catalog();
    }

    /** Everything one scenario needs: objects, a table, a manager, a world, observers and a clock. */
    private static final class Rig {

        final List<SpaceObject> objects = new ArrayList<>();
        final List<WorldPoint> players = new ArrayList<>();
        final List<WorldPoint> hulls = new ArrayList<>();
        final FakeRealizationWorld world = new FakeRealizationWorld();
        final ObjectStateTable table;
        ActivationManager manager;
        boolean indexFails;
        double lastSearchRadius;
        BlueprintFactory factory = Blueprints::of;
        long now = 1_000;

        Rig(ContentLimits limits) {
            this.table = new ObjectStateTable(new RecordCap(limits.durableStateRecords()));
            this.manager = newManager(limits);
        }

        /** A rig whose catalog was admitted under another generation's band. */
        Rig(ContentLimits limits, SlabBand band) {
            this.table = new ObjectStateTable(new RecordCap(limits.durableStateRecords()));
            this.manager = newManager(catalog(limits, ContentClass.ASTEROID, 1, band));
        }

        /** A rig whose "rock" type is a different class from the one its objects were built as. */
        Rig(ContentLimits limits, ContentClass rockClass, long rockMinimumRadius) {
            this.table = new ObjectStateTable(new RecordCap(limits.durableStateRecords()));
            this.manager = newManager(catalog(limits, rockClass, rockMinimumRadius));
        }

        ActivationManager newManager(ContentLimits limits) {
            return newManager(catalog(limits));
        }

        ActivationManager newManager(ContentCatalog catalog) {
            ObjectIndex index = (at, radius) -> {
                lastSearchRadius = radius;
                if (indexFails) {
                    throw new IllegalStateException("the index is down");
                }
                return objects.stream()
                        .filter(object -> object.position().distanceTo(at) <= radius + object.radiusMetres())
                        .toList();
            };
            ActivationManager created = new ActivationManager(index, table, factory);
            created.install(catalog);
            return created;
        }

        SpaceObject rock(String path, double x, double z, long radius) {
            SpaceObject object = new SpaceObject(key(path), ROCK, ContentClass.ASTEROID,
                    new WorldPoint(x + 0.5, 100.5, z + 0.5), radius, 1_000L + path.hashCode(), 0);
            objects.add(object);
            return object;
        }

        /** A rock whose centre is at the given height rather than the usual 100. */
        SpaceObject rockAt(String path, double x, double y, double z, long radius) {
            SpaceObject object = new SpaceObject(key(path), ROCK, ContentClass.ASTEROID,
                    new WorldPoint(x + 0.5, y + 0.5, z + 0.5), radius, 1_000L + path.hashCode(), 0);
            objects.add(object);
            return object;
        }

        SpaceObject wreck(String path, double x, double z, long radius) {
            SpaceObject object = new SpaceObject(key(path), WRECK, ContentClass.DERELICT,
                    new WorldPoint(x + 0.5, 100.5, z + 0.5), radius, 2_000L + path.hashCode(), 0);
            objects.add(object);
            return object;
        }

        /** Every player in the dimension, whether or not their sky works; the observers when null. */
        List<WorldPoint> present;

        /** One server tick as the server runs it: a pass only when one is due. */
        void tick() {
            now++;
            world.startTick();
            try {
                manager.tick(now, players, hulls, present != null ? present : players, world);
            } finally {
                world.endTick();
            }
        }

        void ticks(int count) {
            for (int i = 0; i < count; i++) {
                tick();
            }
        }

        void step() {
            now++;
            world.startTick();
            manager.update(now, players, hulls, world);
            manager.advance(now, KeepOut.of(players, hulls), world);
            world.endTick();
        }

        void steps(int count) {
            for (int i = 0; i < count; i++) {
                step();
            }
        }

        Optional<ActivationSnapshot.EntryView> view(String path) {
            return manager.snapshot().entries().stream().filter(entry -> entry.key().equals(key(path))).findFirst();
        }

        ActivationState state(String path) {
            return view(path).map(ActivationSnapshot.EntryView::state).orElse(ActivationState.DISTANT);
        }

        ActivationCause cause(String path) {
            return view(path).orElseThrow().cause();
        }
    }

    @Nested
    @DisplayName("states, hysteresis and the grace")
    class States {

        @Test
        @DisplayName("a player approaches, the object builds and goes active; at 230 m it is held by hysteresis; "
                + "beyond 256 m it is released after exactly 200 ticks")
        void lifecycle() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 0, 0, 20);
            rig.players.add(at(2_000));
            rig.steps(3);
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            assertEquals(List.of(), rig.manager.snapshot().entries());

            rig.players.set(0, at(150));
            rig.step();
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            assertEquals(ActivationCause.PLAYER_RANGE, rig.cause("a"));
            rig.steps(30);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(ActivationCause.PLAYER_RANGE, rig.cause("a"));
            assertTrue(rig.table.get(key("a")).orElseThrow().realized());

            rig.players.set(0, at(250));
            rig.step();
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(ActivationCause.HYSTERESIS, rig.cause("a"));

            rig.players.set(0, at(330));
            rig.step();
            assertEquals(ActivationState.RELEASING, rig.state("a"));
            assertEquals(ActivationCause.GRACE, rig.cause("a"));
            for (int tick = 1; tick <= ActivationPolicy.GRACE_TICKS - 1; tick++) {
                rig.step();
                assertEquals(ActivationState.RELEASING, rig.state("a"), "tick " + tick + " of the grace");
            }
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("a"), "gone at exactly 200 ticks");
            assertEquals(0, rig.manager.snapshot().ticketedChunks());
            assertTrue(rig.table.get(key("a")).orElseThrow().realized(), "released, not forgotten");
        }

        @Test
        @DisplayName("coming back during the grace returns to active with no second realization")
        void returnDuringGrace() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 0, 0, 20);
            rig.players.add(at(150));
            rig.steps(30);
            long placed = rig.manager.snapshot().placerTotalPlaced();
            int blocks = rig.world.blocks.size();
            rig.players.set(0, at(330));
            rig.steps(151);
            assertEquals(ActivationState.RELEASING, rig.state("a"));
            rig.players.set(0, at(150));
            rig.step();
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(ActivationCause.PLAYER_RANGE, rig.cause("a"));
            rig.steps(300);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(placed, rig.manager.snapshot().placerTotalPlaced());
            assertEquals(blocks, rig.world.blocks.size());
        }

        @Test
        @DisplayName("an object released before it was finished stops building, and nothing more is written")
        void releaseCancelsTheJob() {
            Rig rig = new Rig(limits(32, 50, 512, 65_536));
            rig.rock("a", 0, 0, 40);
            rig.players.add(at(150));
            rig.steps(5);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            rig.players.set(0, at(5_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 2);
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            int written = rig.world.blocks.size();
            assertTrue(written > 0 && written < 50_000, "it was part built: " + written);
            assertEquals(0, rig.manager.snapshot().placerBacklog());
            rig.steps(50);
            assertEquals(written, rig.world.blocks.size());
            assertFalse(rig.table.get(key("a")).orElseThrow().realized(), "an unfinished object is not realized");
        }

        @Test
        @DisplayName("the trigger is the object's edge, not its centre: 192 m from the edge is in, 193 m is not")
        void edgeNotCentre() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 0, 0, 20);
            rig.players.add(at(212));
            rig.step();
            assertEquals(ActivationState.ACTIVATING, rig.state("a"), "212 - 20 = 192");
            Rig outside = new Rig(ContentLimits.standard());
            outside.rock("a", 0, 0, 20);
            outside.players.add(at(213));
            outside.step();
            assertEquals(ActivationState.DISTANT, outside.state("a"));
        }

        @Test
        @DisplayName("a type's own range replaces the default, and a limit changes the default")
        void ranges() {
            ContentLimits base = ContentLimits.standard();
            ContentLimits shortRange = new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(),
                    base.maxCurated(), base.maxAddressableObjects(), base.projectedPerObserver(),
                    base.plannedCellCache(), base.cellsPerQuery(), 32, 2_048, 100, 512, 65_536, 32, 20_000);
            Rig rig = new Rig(shortRange);
            rig.rock("a", 0, 0, 20);
            rig.players.add(at(150));
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("a"), "150 - 20 = 130 is past a 100 m range");
            rig.players.set(0, at(119));
            rig.step();
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
        }
    }

    @Nested
    @DisplayName("what the listing says about a building object (review M11)")
    class Listing {

        @Test
        @DisplayName("an object still being built that nobody is within range of but something is within the "
                + "release range says HYSTERESIS, not the trigger that has since left")
        void buildingUnderHysteresis() {
            Rig rig = new Rig(limits(32, 50, 512, 65_536));
            rig.rock("a", 0, 0, 40);
            rig.players.add(at(140));
            rig.steps(3);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            assertEquals(ActivationCause.PLAYER_RANGE, rig.cause("a"));
            rig.players.set(0, at(290));
            rig.steps(3);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"), "still building");
            assertEquals(ActivationCause.HYSTERESIS, rig.cause("a"));
            rig.players.set(0, at(140));
            rig.steps(3);
            assertEquals(ActivationCause.PLAYER_RANGE, rig.cause("a"), "and back");
        }
    }

    @Nested
    @DisplayName("an object that cannot be built is refused and isolated, never a stall for the server (review I1)")
    class Refusal {

        private SpaceObject station(Rig rig, String path, double x, long radius) {
            SpaceObject object = new SpaceObject(key(path), ROCK, ContentClass.STATION,
                    new WorldPoint(x + 0.5, 100.5, 0.5), radius, 5L + path.hashCode(), 0);
            rig.objects.add(object);
            return object;
        }

        @Test
        @DisplayName("a record whose radius is below its class's minimum (a type edited from asteroid to station) "
                + "is DEFERRED with ADMISSION_REFUSED once, and an unrelated object still builds and finishes")
        void aBadRecordDoesNotStopOthers() {
            Rig rig = new Rig(ContentLimits.standard(), ContentClass.STATION, 16);
            SpaceObject small = station(rig, "small", 0, 20);
            rig.table.restore(List.of(new ObjectState(small.key(), true, false, 6, 5L, 0, 100, 0)));
            station(rig, "other", 3_000, 20);
            rig.players.add(at(100));
            rig.players.add(at(3_100));
            rig.steps(400);

            assertEquals(ActivationState.DEFERRED, rig.state("small"));
            assertEquals(ActivationCause.ADMISSION_REFUSED, rig.cause("small"));
            assertTrue(rig.view("small").orElseThrow().detail().contains("6"), "it says what is wrong");
            assertEquals(ActivationState.ACTIVE, rig.state("other"), "an unrelated object near another player builds");
            assertTrue(rig.table.get(key("other")).orElseThrow().realized());
            List<ActivationEvent> events = rig.manager.drainEvents();
            assertEquals(1, events.stream().filter(ActivationEvent::isDeferral).count(), "said once");
            assertEquals(1L, rig.manager.snapshot().counters().get(ActivationCause.ADMISSION_REFUSED));
        }

        @Test
        @DisplayName("an object whose blueprint cannot be made gets no record and no entry: nothing is begun before "
                + "the build is known to be possible")
        void nothingBegunBeforeTheBuildIsKnown() {
            Rig rig = new Rig(ContentLimits.standard(), ContentClass.STATION, 16);
            station(rig, "tiny", 0, 6);
            rig.players.add(at(100));
            rig.steps(30);
            assertEquals(ActivationState.DEFERRED, rig.state("tiny"));
            assertEquals(ActivationCause.ADMISSION_REFUSED, rig.cause("tiny"));
            assertEquals(Optional.empty(), rig.table.get(key("tiny")), "no record was begun");
            assertEquals(0, rig.manager.snapshot().ticketedChunks());
            assertEquals(0, rig.manager.snapshot().placerBacklog());
        }

        @Test
        @DisplayName("a blueprint factory that throws for one object refuses that object with the reason, and the "
                + "next object in the same pass is admitted")
        void aThrowingFactoryIsIsolated() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.factory = (contentClass, key, seed, radius) -> {
                if (key.equals(key("bad"))) {
                    throw new IllegalStateException("boom");
                }
                return Blueprints.of(contentClass, key, seed, radius);
            };
            rig.manager = rig.newManager(ContentLimits.standard());
            rig.rock("bad", 0, 0, 20);
            rig.rock("good", 50, 0, 20);
            rig.players.add(at(100));
            rig.steps(60);
            assertEquals(ActivationState.DEFERRED, rig.state("bad"));
            assertEquals(ActivationCause.ADMISSION_REFUSED, rig.cause("bad"));
            assertTrue(rig.view("bad").orElseThrow().detail().contains("IllegalStateException: boom"),
                    rig.view("bad").orElseThrow().detail());
            assertEquals(Optional.empty(), rig.table.get(key("bad")), "nothing begun for it");
            assertEquals(ActivationState.ACTIVE, rig.state("good"));
        }

        @Test
        @DisplayName("a refusal does not evict anything to make room for an object that then cannot be built")
        void noEvictionForARefusal() {
            Rig rig = new Rig(limits(1, 2_048, 512, 65_536), ContentClass.STATION, 16);
            rig.wreck("held", 0, 0, 20);
            station(rig, "tiny", 2_000, 6);
            rig.players.add(at(100));
            rig.steps(5);
            rig.players.set(0, at(250));
            rig.players.add(at(2_100));
            rig.steps(10);
            assertEquals(ActivationState.ACTIVE, rig.state("held"), "still held by hysteresis, never evicted");
            assertEquals(0L, rig.manager.snapshot().counters().getOrDefault(ActivationCause.CAP_EVICTED, 0L));
        }
    }

    @Nested
    @DisplayName("an object whose build throws is refused and the others carry on (review m7)")
    class BuildFailure {

        @Test
        @DisplayName("a world that throws while one object is built defers it with ADMISSION_REFUSED and the reason, "
                + "once, and an unrelated object still builds; a reload tries again")
        void aBuildThatThrows() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.world.failAtX = 0;
            rig.rock("bad", 0, 0, 12);
            rig.rock("good", 3_000, 0, 12);
            rig.players.add(at(60));
            rig.players.add(at(3_060));
            rig.steps(200);
            assertEquals(ActivationState.DEFERRED, rig.state("bad"));
            assertEquals(ActivationCause.ADMISSION_REFUSED, rig.cause("bad"));
            assertTrue(rig.view("bad").orElseThrow().detail().contains("its build failed"),
                    rig.view("bad").orElseThrow().detail());
            assertEquals(ActivationState.ACTIVE, rig.state("good"));
            assertEquals(rig.view("good").orElseThrow().chunks(), rig.manager.snapshot().ticketedChunks(),
                    "the failed object holds no chunks");
            List<ActivationEvent> deferrals = rig.manager.drainEvents().stream()
                    .filter(ActivationEvent::isDeferral).toList();
            assertEquals(1, deferrals.size(), "said once, not retried every pass");
            assertTrue(deferrals.get(0).failure() instanceof IllegalStateException,
                    "the event carries what was thrown, with its stack, so the log can show where (review m-f)");
            assertTrue(deferrals.get(0).failure().getStackTrace().length > 0);
            rig.manager.install(catalog(ContentLimits.standard()));
            rig.steps(60);
            assertEquals(ActivationState.DEFERRED, rig.state("bad"), "it was tried again and fails again");
            assertEquals(1, rig.manager.drainEvents().stream()
                    .filter(event -> event.cause() == ActivationCause.ADMISSION_REFUSED).count());
        }
    }

    @Nested
    @DisplayName("a build that failed and is tried again after a reload is a new build (review m-h)")
    class RetriedBuild {

        @Test
        @DisplayName("a build that stalled, threw, and is retried after a reload is told as stalled again when it "
                + "stalls again: the once-per-build flag belongs to a build, not to the entry that is reused")
        void aRetriedBuildIsToldAgain() {
            ContentLimits limits = limits(32, 100, 512, 65_536);
            Rig rig = new Rig(limits);
            rig.rock("a", 0, 0, 12);
            rig.players.add(at(0));
            rig.steps(60);
            assertEquals(1, rig.manager.drainEvents().stream()
                    .filter(event -> event.cause() == ActivationCause.OCCUPIED).count(), "told for the first build");
            rig.players.set(0, at(100));
            rig.world.failWrites = true;
            rig.steps(3);
            assertEquals(ActivationState.DEFERRED, rig.state("a"));
            assertEquals(ActivationCause.ADMISSION_REFUSED, rig.cause("a"));
            rig.world.failWrites = false;
            rig.manager.install(catalog(limits));
            rig.players.set(0, at(0));
            rig.steps(80);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            assertEquals(ActivationCause.OCCUPIED, rig.cause("a"), "the retried build stalls again");
            assertEquals(1, rig.manager.drainEvents().stream()
                    .filter(event -> event.cause() == ActivationCause.OCCUPIED).count(),
                    "and is told, once, for the second build");
        }
    }

    @Nested
    @DisplayName("the server's tick: a failed pass never stops the placer or the tickets (review I1)")
    class TickIsolation {

        @Test
        @DisplayName("when the activation pass throws, the placer still runs that tick and the held object is "
                + "still built and kept")
        void advanceRunsEvenWhenThePassFails() {
            Rig rig = new Rig(limits(32, 2_048, 512, 65_536));
            rig.rock("a", 0, 0, 40);
            rig.players.add(at(150));
            rig.tick();
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            long lastPass = rig.now;
            rig.indexFails = true;
            int before = rig.world.blocks.size();
            while (rig.now - lastPass < ActivationPolicy.PASS_INTERVAL_TICKS - 1) {
                rig.tick();
            }
            int beforeFailingTick = rig.world.blocks.size();
            assertTrue(beforeFailingTick > before, "it builds between passes");
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                    () -> rig.tick());
            assertTrue(rig.world.blocks.size() > beforeFailingTick, "the placer ran in the tick whose pass threw");
            rig.indexFails = false;
            rig.steps(1);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"), "the object is still tracked and building");
        }

        @Test
        @DisplayName("a pass that threw keeps reporting itself as failing through the ticks between passes, until "
                + "a pass succeeds (review m1: a latch cleared by an ordinary tick said it again every pass)")
        void aFailingPassStaysFailingUntilAPassSucceeds() {
            Rig rig = new Rig(limits(32, 2_048, 512, 65_536));
            rig.rock("a", 0, 0, 40);
            rig.players.add(at(150));
            rig.tick();
            assertFalse(rig.manager.failing());
            rig.indexFails = true;
            for (int tick = 0; tick < ActivationPolicy.PASS_INTERVAL_TICKS - 1; tick++) {
                rig.tick();
                assertFalse(rig.manager.failing(), "no pass has run yet");
            }
            int throwing = 0;
            for (int tick = 0; tick < 43; tick++) {
                try {
                    rig.tick();
                } catch (IllegalStateException failure) {
                    throwing++;
                }
                assertTrue(rig.manager.failing(), "still failing at tick " + tick);
            }
            assertEquals(9, throwing, "one pass in five throws, and the ticks between do not");
            rig.indexFails = false;
            for (int tick = 0; tick < 2; tick++) {
                rig.tick();
                assertTrue(rig.manager.failing(), "the ticks before the next pass cannot say it recovered");
            }
            rig.tick();
            assertFalse(rig.manager.failing(), "a pass that worked");
        }

        @Test
        @DisplayName("a world that throws while one held object's chunk is kept resident stops nothing else: the "
                + "placer runs, another object is built and kept, the same object's other chunks are renewed, "
                + "and the tick still reports it (review m-g)")
        void aTicketRenewalThatThrows() {
            Rig rig = new Rig(limits(32, 2_048, 512, 65_536));
            rig.rock("bad", 0, 0, 12);
            rig.rock("good", 3_000, 0, 12);
            rig.players.add(at(60));
            rig.players.add(at(3_060));
            rig.world.failKeepAt.add(FakeRealizationWorld.chunkKey(0, 0));
            int thrown = 0;
            for (int tick = 0; tick < 60; tick++) {
                try {
                    rig.tick();
                } catch (IllegalStateException failure) {
                    thrown++;
                    assertTrue(failure.getMessage().contains("refused to keep 0,0"), failure.getMessage());
                }
            }
            assertTrue(thrown > 50, "it is told every tick it goes on: " + thrown);
            assertEquals(ActivationState.ACTIVE, rig.state("good"), "the other object is built and finished");
            assertTrue(rig.table.get(key("good")).orElseThrow().realized());
            assertEquals(ActivationState.ACTIVE, rig.state("bad"), "the object whose chunk failed is built too");
            assertTrue(rig.world.renewals.getOrDefault(FakeRealizationWorld.chunkKey(-1, -1), 0) > 40,
                    "its other chunks are renewed on every try, not skipped: "
                            + rig.world.renewals.get(FakeRealizationWorld.chunkKey(-1, -1)));
            assertTrue(rig.manager.failing());
            rig.world.failKeepAt.clear();
            rig.tick();
            assertFalse(rig.manager.failing(), "it worked on the next try, which comes at once and not in a second");
        }

        @Test
        @DisplayName("a ticket renewal that failed stops counting as failing when the object is let go, so a failure "
                + "that can no longer recur is not held against the next one (review m-g)")
        void aFailingObjectThatIsReleased() {
            Rig rig = new Rig(limits(32, 2_048, 512, 65_536));
            rig.rock("bad", 0, 0, 12);
            rig.players.add(at(60));
            rig.world.failKeepAt.add(FakeRealizationWorld.chunkKey(0, 0));
            for (int tick = 0; tick < 20; tick++) {
                try {
                    rig.tick();
                } catch (IllegalStateException expected) {
                    // told, and the test goes on
                }
            }
            assertTrue(rig.manager.failing());
            rig.players.set(0, at(5_000));
            for (int tick = 0; tick < ActivationPolicy.GRACE_TICKS + 20; tick++) {
                try {
                    rig.tick();
                } catch (IllegalStateException expected) {
                    // told while it is still held
                }
            }
            assertEquals(ActivationState.DISTANT, rig.state("bad"));
            assertFalse(rig.manager.failing(), "nothing is held, so nothing is failing");
        }

        @Test
        @DisplayName("a pass runs every five ticks, and the placer and tickets run every tick")
        void passEveryFiveTicks() {
            Rig rig = new Rig(limits(32, 50, 512, 65_536));
            rig.rock("a", 0, 0, 40);
            rig.players.add(at(5_000));
            rig.tick();
            rig.players.set(0, at(150));
            for (int i = 1; i < ActivationPolicy.PASS_INTERVAL_TICKS; i++) {
                rig.tick();
                assertEquals(ActivationState.DISTANT, rig.state("a"), "no pass yet, tick " + i);
            }
            rig.tick();
            assertEquals(ActivationState.ACTIVATING, rig.state("a"), "the fifth tick after the first is a pass");
        }
    }

    @Nested
    @DisplayName("the cap: protection beats it")
    class Cap {

        private Rig threeObjects(int maxActive) {
            Rig rig = new Rig(limits(maxActive, 2_048, 512, 65_536));
            rig.rock("a", 0, 0, 6);
            rig.rock("b", 2_000, 0, 6);
            rig.rock("c", 4_000, 0, 6);
            return rig;
        }

        @Test
        @DisplayName("with the cap full of protected objects a new demand is deferred once, and neither protected "
                + "object is ever evicted; when one loses its protection it is evicted for the demand")
        void protectedIsNeverEvicted() {
            Rig rig = threeObjects(2);
            rig.players.add(at(100));
            rig.players.add(at(2_100));
            rig.steps(3);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(ActivationState.ACTIVE, rig.state("b"));
            rig.manager.drainEvents();
            rig.players.add(at(4_100));
            rig.steps(100);
            assertEquals(ActivationState.DEFERRED, rig.state("c"));
            assertEquals(ActivationCause.CAP_DEFERRED, rig.cause("c"));
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(ActivationState.ACTIVE, rig.state("b"));
            List<ActivationEvent> events = rig.manager.drainEvents();
            assertEquals(1, events.stream().filter(ActivationEvent::isDeferral).count(), "one warning, not one a pass");
            assertEquals(0, events.stream().filter(ActivationEvent::isEviction).count());
            assertEquals(1L, rig.manager.snapshot().counters().get(ActivationCause.CAP_DEFERRED));

            rig.players.set(0, at(100_000));
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            assertEquals(ActivationState.ACTIVE, rig.state("b"), "b is still protected");
            assertTrue(rig.state("c") == ActivationState.ACTIVE || rig.state("c") == ActivationState.ACTIVATING);
            ActivationEvent eviction = rig.manager.drainEvents().stream().filter(ActivationEvent::isEviction)
                    .findFirst().orElseThrow();
            assertEquals(key("a"), eviction.key());
            assertEquals(ActivationCause.CAP_EVICTED, eviction.cause());
            assertTrue(eviction.detail().contains("voidcraft:c"), eviction.detail());
            assertEquals(1L, rig.manager.snapshot().counters().get(ActivationCause.CAP_EVICTED));
        }

        @Test
        @DisplayName("the unprotected object that has been unprotected the longest is evicted first, whichever key "
                + "it has")
        void longestUnprotectedFirst() {
            for (boolean aFirst : new boolean[] {true, false}) {
                Rig rig = threeObjects(2);
                rig.players.add(at(100));
                rig.players.add(at(2_100));
                rig.steps(3);
                int first = aFirst ? 0 : 1;
                int second = aFirst ? 1 : 0;
                rig.players.set(first, at(first == 0 ? 250 : 2_250));
                rig.steps(11);
                rig.players.set(second, at(second == 0 ? 250 : 2_250));
                rig.steps(2);
                assertEquals(ActivationCause.HYSTERESIS, rig.cause("a"));
                assertEquals(ActivationCause.HYSTERESIS, rig.cause("b"));
                rig.players.add(at(4_100));
                rig.step();
                String evicted = aFirst ? "a" : "b";
                String kept = aFirst ? "b" : "a";
                assertEquals(ActivationState.DISTANT, rig.state(evicted), evicted + " has been unprotected longer");
                assertEquals(ActivationState.ACTIVE, rig.state(kept));
                assertNotNull(rig.view("c"));
            }
        }

        @Test
        @DisplayName("an object that goes back from its grace into the hysteresis band keeps the time it has been "
                + "unprotected, so it is still the one evicted first (review M1)")
        void clockSurvivesTheGrace() {
            Rig rig = threeObjects(2);
            rig.players.add(at(100));
            rig.players.add(at(2_100));
            rig.steps(3);
            rig.players.set(0, at(400));
            rig.steps(21);
            assertEquals(ActivationState.RELEASING, rig.state("a"), "a lost its protection first and is in its grace");
            rig.players.set(1, at(2_250));
            rig.steps(21);
            rig.players.set(0, at(250));
            rig.steps(2);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(ActivationCause.HYSTERESIS, rig.cause("a"));
            assertEquals(ActivationCause.HYSTERESIS, rig.cause("b"));
            rig.players.add(at(4_100));
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("a"), "unprotected since before b");
            assertEquals(ActivationState.ACTIVE, rig.state("b"));
        }

        @Test
        @DisplayName("an observer at the edge of the range does not make a new deferral every time they cross it: "
                + "one event for the whole episode, until nothing is within the release range (review M2)")
        void deferralIsOneEventPerEpisode() {
            Rig rig = new Rig(limits(1, 2_048, 512, 65_536));
            rig.rock("a", 0, 0, 6);
            rig.rock("b", 2_000, 0, 6);
            rig.players.add(at(100));
            rig.players.add(at(2_100));
            rig.steps(3);
            assertEquals(ActivationState.DEFERRED, rig.state("b"));
            rig.manager.drainEvents();
            for (int i = 0; i < 100; i++) {
                rig.players.set(1, at(2_000 + 6 + (i % 2 == 0 ? 191 : 194)));
                rig.step();
            }
            assertEquals(ActivationState.DEFERRED, rig.state("b"), "still wanted, still waiting");
            assertEquals(0, rig.manager.drainEvents().stream().filter(ActivationEvent::isDeferral).count(),
                    "the one deferral was already told");
            rig.players.set(1, at(100_000));
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("b"), "nothing within the release range ends the episode");
            rig.players.set(1, at(2_100));
            rig.step();
            assertEquals(ActivationState.DEFERRED, rig.state("b"));
            assertEquals(1, rig.manager.drainEvents().stream().filter(ActivationEvent::isDeferral).count(),
                    "a new episode is told again");
        }

        @Test
        @DisplayName("two objects that lost their protection on the same tick: the lower key is evicted")
        void tieGoesToTheKey() {
            Rig rig = threeObjects(2);
            rig.players.add(at(100));
            rig.players.add(at(2_100));
            rig.steps(3);
            rig.players.set(0, at(250));
            rig.players.set(1, at(2_250));
            rig.steps(2);
            rig.players.add(at(4_100));
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            assertEquals(ActivationState.ACTIVE, rig.state("b"));
        }

        @Test
        @DisplayName("demands are served nearest first and then by key, and the rest are deferred")
        void nearestFirst() {
            Rig rig = new Rig(limits(1, 2_048, 512, 65_536));
            rig.rock("a_far", 130, 0, 6);
            rig.rock("z_near", 100, 0, 6);
            rig.players.add(pt(0.5, 0.5));
            rig.step();
            assertTrue(rig.state("z_near") != ActivationState.DEFERRED, "the nearer one is admitted");
            assertEquals(ActivationState.DEFERRED, rig.state("a_far"));

            Rig tie = new Rig(limits(1, 2_048, 512, 65_536));
            tie.rock("e2", 100, 0, 6);
            tie.rock("e1", -100, 0, 6);
            tie.players.add(pt(0.5, 0.5));
            tie.step();
            assertTrue(tie.state("e1") != ActivationState.DEFERRED, "equally near: the lower key");
            assertEquals(ActivationState.DEFERRED, tie.state("e2"));
        }

        @Test
        @DisplayName("a deferred object is admitted when a slot frees, and dropped when its observer leaves")
        void deferredIsRetried() {
            Rig rig = new Rig(limits(1, 2_048, 512, 65_536));
            rig.rock("a", 0, 0, 6);
            rig.rock("b", 2_000, 0, 6);
            rig.players.add(at(100));
            rig.players.add(at(2_100));
            rig.steps(3);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(ActivationState.DEFERRED, rig.state("b"));
            rig.players.set(0, at(100_000));
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("a"), "evicted for b");
            assertTrue(rig.state("b") != ActivationState.DEFERRED);
            Rig leaving = new Rig(limits(1, 2_048, 512, 65_536));
            leaving.rock("a", 0, 0, 6);
            leaving.rock("b", 2_000, 0, 6);
            leaving.players.add(at(100));
            leaving.players.add(at(2_100));
            leaving.steps(3);
            leaving.players.set(1, at(100_000));
            leaving.step();
            assertEquals(ActivationState.DISTANT, leaving.state("b"));
            assertEquals(ActivationState.ACTIVE, leaving.state("a"));
        }

        @Test
        @DisplayName("evicting is only done if it makes room: a demand bigger than the ticket cap evicts nobody")
        void evictionMustMakeRoom() {
            Rig rig = new Rig(limits(32, 2_048, 2, 65_536));
            rig.rock("a", 8, 8, 6);
            rig.rock("d", 1_000, 1_000, 40);
            rig.players.add(pt(108.5, 0.5));
            rig.steps(3);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(1, rig.manager.snapshot().ticketedChunks());
            rig.players.set(0, pt(250.5, 0.5));
            rig.steps(2);
            assertEquals(ActivationCause.HYSTERESIS, rig.cause("a"));
            rig.players.add(pt(1_100.5, 1_000.5));
            rig.steps(5);
            assertEquals(ActivationState.DEFERRED, rig.state("d"));
            assertEquals(ActivationCause.CAP_DEFERRED, rig.cause("d"));
            assertTrue(rig.view("d").orElseThrow().detail().contains("chunks"), rig.view("d").orElseThrow().detail());
            assertEquals(ActivationState.ACTIVE, rig.state("a"), "a was not evicted in vain");
            assertEquals(0L, rig.manager.snapshot().counters().getOrDefault(ActivationCause.CAP_EVICTED, 0L));
        }

        @Test
        @DisplayName("a reload that lowers the cap evicts the unprotected, and never a protected one")
        void reloadLowersTheCap() {
            Rig rig = threeObjects(3);
            rig.players.add(at(100));
            rig.players.add(at(2_100));
            rig.players.add(at(4_100));
            rig.steps(3);
            rig.players.set(0, at(250));
            rig.players.set(1, at(2_250));
            rig.steps(2);
            rig.manager.install(catalog(limits(1, 2_048, 512, 65_536)));
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            assertEquals(ActivationState.DISTANT, rig.state("b"));
            assertEquals(ActivationState.ACTIVE, rig.state("c"), "c is protected and stays");
            assertEquals(2L, rig.manager.snapshot().counters().get(ActivationCause.CAP_EVICTED));
            rig.players.set(2, at(4_100));
            rig.players.add(at(2_100));
            rig.steps(3);
            assertEquals(ActivationState.ACTIVE, rig.state("c"), "still never evicted over the lowered cap");
            assertEquals(ActivationState.DEFERRED, rig.state("b"));
        }
    }

    @Nested
    @DisplayName("a hull and a player on one object")
    class Hull {

        @Test
        @DisplayName("a hull alone holds with HULL_RANGE out to 320 m of the edge and hysteresis out to 384 m")
        void hullRanges() {
            Rig inside = new Rig(ContentLimits.standard());
            inside.rock("a", 0, 0, 6);
            inside.hulls.add(at(326));
            inside.step();
            assertTrue(inside.state("a") != ActivationState.DISTANT, "326 - 6 = 320");
            assertEquals(ActivationCause.HULL_RANGE, inside.cause("a"));
            Rig outside = new Rig(ContentLimits.standard());
            outside.rock("a", 0, 0, 6);
            outside.hulls.add(at(327));
            outside.step();
            assertEquals(ActivationState.DISTANT, outside.state("a"), "a player would have activated it, a hull "
                    + "just out of range does not");
            inside.steps(3);
            inside.hulls.set(0, at(380));
            inside.step();
            assertEquals(ActivationState.ACTIVE, inside.state("a"));
            assertEquals(ActivationCause.HYSTERESIS, inside.cause("a"));
            inside.hulls.set(0, at(391));
            inside.step();
            assertEquals(ActivationState.RELEASING, inside.state("a"));
        }

        @Test
        @DisplayName("the player is the cause shown, the hull keeps it when the player leaves, and it never "
                + "flaps through RELEASING")
        void playerThenHull() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 0, 0, 6);
            rig.hulls.add(at(300));
            rig.players.add(at(100));
            rig.steps(3);
            assertEquals(ActivationCause.PLAYER_RANGE, rig.cause("a"));
            rig.players.clear();
            Set<ActivationState> seen = EnumSet.noneOf(ActivationState.class);
            for (int i = 0; i < 60; i++) {
                rig.step();
                seen.add(rig.state("a"));
            }
            assertEquals(Set.of(ActivationState.ACTIVE), seen);
            assertEquals(ActivationCause.HULL_RANGE, rig.cause("a"));
        }
    }

    @Nested
    @DisplayName("two observers, one object")
    class TwoObservers {

        @Test
        @DisplayName("two players near one object make one entry, one build and the same ticket renewals as one")
        void oneEntryOneBuild() {
            Rig one = new Rig(ContentLimits.standard());
            one.rock("a", 8, 8, 20);
            one.players.add(at(100));
            Rig two = new Rig(ContentLimits.standard());
            two.rock("a", 8, 8, 20);
            two.players.add(at(100));
            two.players.add(at(120));
            one.steps(100);
            two.steps(100);
            assertEquals(1, two.manager.snapshot().entries().size());
            assertEquals(one.world.blocks.size(), two.world.blocks.size());
            assertEquals(one.manager.snapshot().placerTotalPlaced(), two.manager.snapshot().placerTotalPlaced());
            assertEquals(one.world.renewals, two.world.renewals);
            assertEquals(one.manager.snapshot().renewalSets(), two.manager.snapshot().renewalSets());
            long sets = two.manager.snapshot().renewalSets();
            assertTrue(sets >= 5 && sets <= 6, "one set a second for 100 ticks, got " + sets);
            assertEquals(1, two.table.size());
        }
    }

    @Nested
    @DisplayName("what is not made of blocks is never realized (slice 3)")
    class NotBlocks {

        @Test
        @DisplayName("a player standing in an anomaly's field activates nothing, records nothing and places nothing, "
                + "and a rock beside it still activates")
        void anomalyIsLeftAlone() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.objects.add(new SpaceObject(key("current"), ION, ContentClass.ANOMALY, new WorldPoint(0.5, 100.5, 0.5),
                    96, 7L, 0));
            rig.players.add(at(10));
            rig.steps(60);
            assertEquals(List.of(), rig.manager.snapshot().entries());
            assertEquals(0, rig.table.size());
            assertEquals(0, rig.world.blocks.size());
            rig.rock("beside", 200, 0, 20);
            rig.players.add(at(150));
            rig.steps(60);
            assertEquals(ActivationState.ACTIVE, rig.state("beside"));
            assertEquals(1, rig.table.size());
            assertEquals(ActivationState.DISTANT, rig.state("current"));
        }
    }

    @Nested
    @DisplayName("the durable-state cap")
    class StateCap {

        @Test
        @DisplayName("at the cap an object with no record defers with STATE_CAP once, and objects that have a "
                + "record still activate")
        void deferralAtTheCap() {
            Rig rig = new Rig(limits(32, 2_048, 512, 3));
            for (String name : List.of("x", "y", "z")) {
                SpaceObject object = rig.rock(name, name.charAt(0) * 100, 0, 6);
                rig.table.begin(object);
                rig.table.complete(object.key());
            }
            rig.rock("w", 5_000, 0, 6);
            rig.players.add(at(5_100));
            rig.players.add(at('x' * 100 + 100));
            rig.steps(50);
            assertEquals(ActivationState.DEFERRED, rig.state("w"));
            assertEquals(ActivationCause.STATE_CAP, rig.cause("w"));
            assertEquals(ActivationState.ACTIVE, rig.state("x"), "x has a record, so it is not a new realization");
            assertEquals(3, rig.table.size(), "nothing was added and nothing was lost");
            List<ActivationEvent> events = rig.manager.drainEvents();
            assertEquals(1, events.stream().filter(ActivationEvent::isDeferral).count());
            assertEquals(1L, rig.manager.snapshot().counters().get(ActivationCause.STATE_CAP));
            assertTrue(rig.view("w").orElseThrow().detail().contains("3"), rig.view("w").orElseThrow().detail());
        }
    }

    @Nested
    @DisplayName("who the placer serves first (review M12)")
    class Priority {

        /** When each object's build finished, from the events. */
        private Map<String, Long> finishedAt(Rig rig) {
            Map<String, Long> done = new java.util.HashMap<>();
            for (ActivationEvent event : rig.manager.drainEvents()) {
                if (event.from() == ActivationState.ACTIVATING && event.to() == ActivationState.ACTIVE) {
                    done.put(event.key().path(), event.tick());
                }
            }
            return done;
        }

        @Test
        @DisplayName("a small object a player has just come to is built ahead of a huge one that was queued first")
        void smallIsNotStarvedBehindHuge() {
            Rig rig = new Rig(limits(32, 2_048, 512, 65_536));
            rig.rock("huge", 0, 0, 40);
            rig.rock("small", 3_000, 0, 6);
            rig.players.add(at(100));
            rig.steps(5);
            assertEquals(ActivationState.ACTIVATING, rig.state("huge"));
            rig.players.add(at(3_050));
            rig.steps(8);
            assertEquals(ActivationState.ACTIVE, rig.state("small"), "built within a few ticks");
            assertEquals(ActivationState.ACTIVATING, rig.state("huge"), "the huge one is still going");
        }

        @Test
        @DisplayName("an object a player is within range of is built before one held only by hysteresis, whichever "
                + "was queued first")
        void protectedBeforeHeldOnlyByHysteresis() {
            Rig rig = new Rig(limits(32, 40, 512, 65_536));
            rig.rock("a", 0, 0, 12);
            rig.rock("b", 3_000, 0, 12);
            rig.players.add(at(100));
            rig.steps(3);
            rig.players.set(0, at(250));
            rig.players.add(at(3_100));
            rig.steps(400);
            Map<String, Long> done = finishedAt(rig);
            assertTrue(done.get("b") < done.get("a"), "b is protected, a is held by hysteresis: " + done);
        }

        @Test
        @DisplayName("among protected objects the nearer one is built first, then the lower key")
        void nearestFirst() {
            Rig rig = new Rig(limits(32, 40, 512, 65_536));
            rig.rock("far", 0, 0, 12);
            rig.rock("near", 3_000, 0, 12);
            rig.players.add(at(150));
            rig.steps(2);
            rig.players.add(at(3_050));
            rig.steps(400);
            Map<String, Long> done = finishedAt(rig);
            assertTrue(done.get("near") < done.get("far"), "near is nearer to its player: " + done);
        }
    }

    @Nested
    @DisplayName("nobody is built into: a player or a hull in the way stalls the build, visibly (review I4)")
    class Occupied {

        private int entombed(Rig rig, int cx, int cy, int cz, int half) {
            int blocks = 0;
            for (int dx = -half; dx <= half; dx++) {
                for (int dy = -half; dy <= half; dy++) {
                    for (int dz = -half; dz <= half; dz++) {
                        blocks += rig.world.at(cx + dx, cy + dy, cz + dz) != null ? 1 : 0;
                    }
                }
            }
            return blocks;
        }

        @Test
        @DisplayName("a player standing inside a rock that is being built is never buried: the build goes on around "
                + "them, says OCCUPIED once, is not finished, and fills their cells when they move away")
        void aPlayerInsideTheRock() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 0, 0, 12);
            rig.players.add(at(0));
            rig.ticks(80);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            assertEquals(ActivationCause.OCCUPIED, rig.cause("a"));
            assertFalse(rig.table.get(key("a")).orElseThrow().realized(), "not finished with a player in the way");
            assertEquals(0, entombed(rig, 0, 100, 0, ActivationPolicy.PLAYER_KEEP_OUT_METRES),
                    "no block within reach of the player");
            assertTrue(rig.world.blocks.size() > 2_000, "but the rest of the rock is built");
            List<ActivationEvent> events = rig.manager.drainEvents();
            assertEquals(1, events.stream().filter(event -> event.cause() == ActivationCause.OCCUPIED).count(),
                    "said once, not every tick");
            assertTrue(rig.manager.snapshot().counters().get(ActivationCause.OCCUPIED) > 1L, "counted per tick");

            rig.players.set(0, at(100));
            rig.ticks(40);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertTrue(rig.table.get(key("a")).orElseThrow().realized());
            assertTrue(entombed(rig, 0, 100, 0, 2) > 0, "their cells are filled once they have gone");
        }

        @Test
        @DisplayName("a hull anchored inside the object stalls it the same way, over its larger keep-out")
        void aHullInsideTheRock() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 0, 0, 12);
            rig.hulls.add(at(0));
            rig.ticks(80);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            assertEquals(ActivationCause.OCCUPIED, rig.cause("a"));
            assertEquals(0, entombed(rig, 0, 100, 0, ActivationPolicy.HULL_KEEP_OUT_METRES / 2));
            rig.hulls.set(0, at(100));
            rig.ticks(60);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
        }

        /** A rock built, let go and restarted, so its next activation is a verification of blocks that all stand. */
        private Rig builtThenRestarted(long radius) {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 8, 8, radius);
            rig.players.add(at(150));
            rig.steps(60);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            rig.players.set(0, at(50_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 5);
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            rig.manager = rig.newManager(ContentLimits.standard());
            return rig;
        }

        @Test
        @DisplayName("a player standing on a built object, which a restart verifies, does not hold the check for ever: "
                + "nothing needs writing there, so nothing is occupied (review N1)")
        void aPlayerOnAnIntactObject() {
            Rig rig = builtThenRestarted(12);
            rig.players.set(0, new WorldPoint(8.5, 110.5, 8.5));
            rig.steps(200);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertTrue(rig.manager.simulated(key("a")), "the glyph can go: every block is there");
            assertEquals(0, rig.manager.snapshot().placerTotalPlaced());
            assertEquals(0L, rig.manager.snapshot().counters().getOrDefault(ActivationCause.OCCUPIED, 0L));
        }

        @Test
        @DisplayName("a hull docked beside a built object, inside the hull's keep-out, does not hold the check "
                + "either (review N1)")
        void aHullBesideAnIntactObject() {
            Rig rig = builtThenRestarted(12);
            rig.players.set(0, at(50_000));
            rig.hulls.add(new WorldPoint(8.5, 130.5, 8.5));
            rig.steps(200);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertTrue(rig.manager.simulated(key("a")));
            assertEquals(0L, rig.manager.snapshot().counters().getOrDefault(ActivationCause.OCCUPIED, 0L));
        }

        @Test
        @DisplayName("a player walking across a built object while it is verified does not make it sweep again and "
                + "again: it finishes, and looks at each cell about once (review N1)")
        void aPlayerWalkingAcrossAnIntactObject() {
            Rig rig = builtThenRestarted(30);
            for (int tick = 0; tick < 1_200; tick++) {
                rig.players.set(0, new WorldPoint(8.5 - 10 + (tick / 10) % 20, 100.5, 8.5));
                rig.step();
            }
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(0L, rig.manager.snapshot().counters().getOrDefault(ActivationCause.OCCUPIED, 0L));
            long box = 61L * 61 * 61;
            assertTrue(rig.manager.snapshot().placerTotalExamined() <= box + 1_000,
                    "examined " + rig.manager.snapshot().placerTotalExamined() + " of a box of " + box);
        }

        @Test
        @DisplayName("a player who steps out and back in while an object is being built stalls it more than once but "
                + "is told about once: one event for the whole build (review N1)")
        void theStallIsToldOncePerBuild() {
            Rig rig = new Rig(limits(32, 100, 512, 65_536));
            rig.rock("a", 0, 0, 12);
            rig.players.add(at(0));
            int stalls = 0;
            boolean waiting = false;
            for (int cycle = 0; cycle < 4; cycle++) {
                rig.players.set(0, at(0));
                for (int tick = 0; tick < 60; tick++) {
                    rig.step();
                    boolean now = rig.view("a").map(view -> view.cause() == ActivationCause.OCCUPIED).orElse(false);
                    stalls += now && !waiting ? 1 : 0;
                    waiting = now;
                }
                rig.players.set(0, at(100));
                rig.steps(3);
            }
            assertTrue(stalls >= 2, "it stalled " + stalls + " times: the test must make it stall more than once");
            assertEquals(1, rig.manager.drainEvents().stream()
                    .filter(event -> event.cause() == ActivationCause.OCCUPIED).count());
        }

        @Test
        @DisplayName("once the occupant has moved the listing stops saying someone is in the way: the cause is the "
                + "trigger again and the detail is what the build is doing (review m9)")
        void theListingForgetsTheStallWhenItClears() {
            Rig rig = new Rig(limits(32, 100, 512, 65_536));
            rig.rock("a", 0, 0, 12);
            rig.players.add(at(0));
            rig.steps(60);
            assertEquals(ActivationCause.OCCUPIED, rig.cause("a"));
            assertTrue(rig.view("a").orElseThrow().detail().contains("waiting for them to move"));
            rig.players.set(0, at(100));
            rig.steps(3);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"), "it is building the cells it left");
            assertEquals(ActivationCause.PLAYER_RANGE, rig.cause("a"));
            assertEquals("realizing", rig.view("a").orElseThrow().detail());
        }

        @Test
        @DisplayName("a build that stalls again after it went on says who it waits for again: the cause and the detail "
                + "are told on every stall, the event only once per build (review m-a)")
        void theListingSaysItAgainOnTheSecondStall() {
            Rig rig = new Rig(limits(32, 100, 512, 65_536));
            rig.rock("a", 0, 0, 12);
            rig.players.add(at(0));
            rig.steps(60);
            assertEquals(ActivationCause.OCCUPIED, rig.cause("a"));
            rig.players.set(0, at(100));
            rig.steps(2);
            assertEquals("realizing", rig.view("a").orElseThrow().detail(), "it went on while they were away");
            rig.players.set(0, at(0));
            rig.steps(30);
            assertEquals(ActivationCause.OCCUPIED, rig.cause("a"));
            assertTrue(rig.view("a").orElseThrow().detail().contains("waiting for them to move"),
                    "the second stall says who it waits for, not what the build was doing: "
                            + rig.view("a").orElseThrow().detail());
            assertEquals(1, rig.manager.drainEvents().stream()
                    .filter(event -> event.cause() == ActivationCause.OCCUPIED).count(), "still told once");
        }

        @Test
        @DisplayName("the keep-out follows the positions of every tick, not those of the last activation pass: a "
                + "player who walks into an unbuilt object between two passes is not built into (review m2)")
        void thePositionsAreOfThisTick() {
            Rig rig = new Rig(limits(32, 100, 512, 65_536));
            rig.rock("a", 0, 0, 12);
            rig.players.add(at(60));
            rig.tick();
            assertEquals(ActivationState.ACTIVATING, rig.state("a"), "admitted at the first pass");
            // The next pass is five ticks away; the player walks to the middle of the object now.
            rig.players.set(0, at(0));
            for (int tick = 0; tick < ActivationPolicy.PASS_INTERVAL_TICKS - 1; tick++) {
                rig.tick();
            }
            assertEquals(0, entombed(rig, 0, 100, 0, ActivationPolicy.PLAYER_KEEP_OUT_METRES),
                    "no block within reach of the player, before any pass has seen them");
        }

        @Test
        @DisplayName("a player the sky service is not tracking (their sky threw, or they are outside the envelope) is "
                + "not built into either: where no block goes comes from every player in the dimension, not from "
                + "the observers (review m-e)")
        void aPlayerWhoseSkyFailed() {
            Rig rig = new Rig(limits(32, 100, 512, 65_536));
            rig.rock("a", 0, 0, 12);
            rig.players.add(at(60));
            rig.present = new ArrayList<>(List.of(at(60), at(0)));
            for (int tick = 0; tick < 80; tick++) {
                rig.tick();
            }
            assertEquals(0, entombed(rig, 0, 100, 0, ActivationPolicy.PLAYER_KEEP_OUT_METRES),
                    "no block within reach of the player the sky service has forgotten");
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            assertEquals(ActivationCause.OCCUPIED, rig.cause("a"));
            rig.present.remove(1);
            for (int tick = 0; tick < 40; tick++) {
                rig.tick();
            }
            assertEquals(ActivationState.ACTIVE, rig.state("a"), "built once they have gone");
        }

        @Test
        @DisplayName("a player beside the object, nowhere near its cells, delays nothing")
        void aPlayerBeside() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 0, 0, 12);
            rig.players.add(at(60));
            rig.steps(60);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(0L, rig.manager.snapshot().counters().getOrDefault(ActivationCause.OCCUPIED, 0L));
        }
    }

    @Nested
    @DisplayName("stalls: chunks and budget")
    class Stalls {

        @Test
        @DisplayName("an object whose chunks are not resident says so, and finishes when they arrive")
        void chunksNotResident() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 8, 8, 6);
            for (int cx = -2; cx <= 2; cx++) {
                for (int cz = -2; cz <= 2; cz++) {
                    rig.world.nonResident.add(FakeRealizationWorld.chunkKey(cx, cz));
                }
            }
            rig.players.add(at(100));
            rig.steps(5);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            assertEquals(ActivationCause.CHUNKS_NOT_RESIDENT, rig.cause("a"));
            assertTrue(rig.manager.snapshot().counters().get(ActivationCause.CHUNKS_NOT_RESIDENT) >= 5);
            assertEquals(0, rig.world.blocks.size());
            assertEquals(List.of(), rig.world.violations);
            assertEquals(0, rig.view("a").orElseThrow().residentChunks(), "none of its chunks is loaded yet");
            assertTrue(rig.view("a").orElseThrow().chunks() > 0);
            rig.world.nonResident.clear();
            rig.steps(25);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(rig.view("a").orElseThrow().chunks(), rig.view("a").orElseThrow().residentChunks(),
                    "every chunk of the footprint is loaded and reported so");
        }

        @Test
        @DisplayName("an object whose job the placer has not reached says BUDGET_BACKLOG")
        void budgetBacklog() {
            Rig rig = new Rig(limits(32, 10, 512, 65_536));
            rig.rock("a", 8, 8, 20);
            rig.rock("b", 8, 300, 20);
            rig.players.add(pt(108.5, 150.5));
            rig.steps(2);
            assertEquals(ActivationCause.BUDGET_BACKLOG, rig.cause("b"));
            assertEquals(ActivationState.ACTIVATING, rig.state("b"));
            assertTrue(rig.manager.snapshot().counters().get(ActivationCause.BUDGET_BACKLOG) >= 1);
            assertEquals(10, rig.manager.snapshot().placerBudget());
        }
    }

    @Nested
    @DisplayName("resuming an interrupted realization")
    class Resume {

        @Test
        @DisplayName("it builds from the radius, seed and centre it began with, not from an edited type or a moved "
                + "plan, and a block a player placed survives")
        void recordedGeometry() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("r", 500, 500, 30);
            SpaceObject began = new SpaceObject(key("r"), ROCK, ContentClass.ASTEROID,
                    new WorldPoint(10.5, 100.5, 10.5), 6, 777L, 0);
            rig.table.begin(began);
            rig.world.build(12, 100, 10, SpaceMaterial.HULL_PLATE);
            rig.players.add(at(100));
            rig.steps(20);
            assertEquals(ActivationState.ACTIVE, rig.state("r"));
            assertNull(rig.world.at(500, 100, 500), "nothing is built at the planned position");
            assertTrue(rig.world.at(10, 100, 10) != null);
            assertEquals(SpaceMaterial.HULL_PLATE, rig.world.at(12, 100, 10), "the player's block survives");
            for (long[] write : rig.world.writes) {
                double distance = Math.sqrt(Math.pow(write[0] - 10, 2) + Math.pow(write[1] - 100, 2)
                        + Math.pow(write[2] - 10, 2));
                assertTrue(distance <= 6.0, "a write " + distance + " m from the recorded centre");
            }
            assertTrue(rig.table.get(key("r")).orElseThrow().realized());
        }

        @Test
        @DisplayName("an object a player has touched is resumed without its loot, and one nobody touched gets it")
        void lootOnlyWhenUntouched() {
            for (boolean modified : new boolean[] {false, true}) {
                Rig rig = new Rig(ContentLimits.standard());
                SpaceObject object = rig.wreck("w", 0, 0, 20);
                ObjectState began = new ObjectState(object.key(), false, modified, 20, object.seed(), 0, 100, 0);
                rig.table.restore(List.of(began));
                rig.players.add(at(100));
                rig.steps(40);
                assertEquals(ActivationState.ACTIVE, rig.state("w"));
                boolean chest = rig.world.blocks.containsValue(SpaceMaterial.LOOT_CHEST);
                assertEquals(!modified, chest, "modified=" + modified);
            }
        }

        @Test
        @DisplayName("a mined-out cell of an unfinished object is filled again on resume: stated behaviour")
        void minedCellOfAnUnfinishedObject() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject object = rig.rock("r", 0, 0, 6);
            rig.table.begin(object);
            rig.players.add(at(100));
            rig.steps(5);
            rig.world.mine(0, 100, 0);
            rig.table.restore(List.of(new ObjectState(object.key(), false, false, 6, object.seed(), 0, 100, 0)));
            rig.manager = rig.newManager(ContentLimits.standard());
            rig.steps(10);
            assertTrue(rig.world.at(0, 100, 0) != null);
        }
    }

    @Nested
    @DisplayName("loot is only placed where its record can be kept (review M8)")
    class Loot {

        private long chests(Rig rig) {
            return rig.world.blocks.values().stream().filter(material -> material == SpaceMaterial.LOOT_CHEST)
                    .count();
        }

        @Test
        @DisplayName("a wreck whose record is kept gets its chests, and one whose record cannot be kept (the file "
                + "was unusable) gets none: loot that would be new every boot is not placed")
        void noLootWithoutARecord() {
            Rig kept = new Rig(ContentLimits.standard());
            kept.wreck("w", 0, 0, 22);
            kept.players.add(at(100));
            kept.steps(40);
            assertEquals(ActivationState.ACTIVE, kept.state("w"));
            assertTrue(chests(kept) >= 1, "chests: " + chests(kept));
            assertFalse(kept.world.loot.isEmpty());

            Rig memoryOnly = new Rig(ContentLimits.standard());
            memoryOnly.table.setDurable(false);
            memoryOnly.wreck("w", 0, 0, 22);
            memoryOnly.players.add(at(100));
            memoryOnly.steps(40);
            assertEquals(ActivationState.ACTIVE, memoryOnly.state("w"));
            assertEquals(0, chests(memoryOnly));
            assertTrue(memoryOnly.world.loot.isEmpty());
            assertTrue(memoryOnly.world.blocks.size() > 2_000, "the rest of the wreck is built");
        }
    }

    @Nested
    @DisplayName("recorded geometry of a finished object")
    class RecordedGeometry {

        @Test
        @DisplayName("an object realized at radius 6 keeps it after the plan says 30: effective geometry, "
                + "activation range and simulated all follow the record")
        void keepsTheRadius() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject planned = rig.rock("a", 0, 0, 30);
            rig.table.restore(List.of(new ObjectState(planned.key(), true, false, 6, 5L, 0, 100, 0)));
            assertEquals(6, rig.manager.effective(planned).radiusMetres());
            assertEquals(5L, rig.manager.effective(planned).seed());
            rig.players.add(at(200));
            rig.step();
            assertEquals(ActivationState.DISTANT, rig.state("a"), "200 - 6 = 194 is out of range, 200 - 30 is not");
            rig.players.set(0, at(198));
            rig.step();
            assertTrue(rig.state("a") != ActivationState.DISTANT, "198 - 6 = 192 is in range");
            assertTrue(rig.manager.simulated(planned.key()), "realized and held");
        }

        @Test
        @DisplayName("simulated is false while a first realization is still building, true once it completes, and "
                + "false again once the object is released")
        void simulatedFollowsCompletion() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject object = rig.rock("a", 0, 0, 20);
            assertFalse(rig.manager.simulated(object.key()));
            rig.players.add(at(150));
            rig.step();
            assertEquals(ActivationState.ACTIVATING, rig.state("a"));
            assertFalse(rig.manager.simulated(object.key()), "a rock that is half built is not simulated");
            long version = rig.manager.version();
            rig.steps(30);
            assertTrue(rig.manager.simulated(object.key()));
            assertTrue(rig.manager.version() > version, "the version moved when it flipped");
            rig.players.set(0, at(5_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 2);
            assertFalse(rig.manager.simulated(object.key()));
            assertEquals(ActivationState.DISTANT, rig.state("a"));
        }
    }

    @Nested
    @DisplayName("the modified bit")
    class Touch {

        @Test
        @DisplayName("a block inside the footprint plus one marks the object, one two outside does not, and a second "
                + "touch changes nothing")
        void footprint() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject object = rig.rock("a", 0, 0, 10);
            rig.table.begin(object);
            rig.table.complete(object.key());
            long version = rig.table.version();
            assertEquals(List.of(), rig.manager.touch(13, 100, 0));
            assertEquals(List.of(), rig.manager.touch(12, 100, 0));
            assertFalse(rig.table.get(object.key()).orElseThrow().modified());
            assertEquals(List.of(object.key()), rig.manager.touch(11, 100, 0));
            assertEquals(version + 1, rig.table.version());
            assertEquals(List.of(), rig.manager.touch(0, 100, 0));
            assertEquals(version + 1, rig.table.version());
            assertTrue(rig.table.snapshot().get(0).modified());
            assertEquals(List.of(), rig.manager.touch(0, 112, 0), "y is part of the footprint too");
        }

        @Test
        @DisplayName("a touch, a begun record and a finished repair change nothing a sky shows, so the version a "
                + "sky is coalesced on does not move; a build finishing does (review M5)")
        void theSkyVersionIgnoresWhatASkyDoesNotShow() {
            Rig rig = new Rig(limits(32, 2_048, 512, 65_536));
            rig.rock("a", 0, 0, 20);
            rig.rock("b", 3_000, 0, 30);
            rig.players.add(at(100));
            rig.steps(40);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            long afterBuild = rig.manager.version();
            assertEquals(List.of(key("a")), rig.manager.touch(0, 100, 0));
            assertEquals(afterBuild, rig.manager.version(), "a touch shows in no sky");
            rig.players.add(at(3_050));
            rig.step();
            assertEquals(ActivationState.ACTIVATING, rig.state("b"), "b has begun");
            assertEquals(afterBuild, rig.manager.version(), "beginning a record shows in no sky");
            rig.steps(60);
            assertEquals(ActivationState.ACTIVE, rig.state("b"));
            assertTrue(rig.manager.version() > afterBuild, "b became SIMULATED: that is a change");
        }

        @Test
        @DisplayName("an object that has not begun has no blocks and nothing to mark")
        void notBegun() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 0, 0, 10);
            assertEquals(List.of(), rig.manager.touch(0, 100, 0));
            assertEquals(0, rig.table.size());
        }

        @Test
        @DisplayName("an object whose height the plan has since changed by up to the slab's height is still found at "
                + "its recorded centre, held or not")
        void heightEditedPlan() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject planned = new SpaceObject(key("a"), ROCK, ContentClass.ASTEROID,
                    new WorldPoint(0.5, 300.5, 0.5), 10, 1L, 0);
            rig.objects.add(planned);
            rig.table.restore(List.of(new ObjectState(planned.key(), true, false, 10, 1L, 0, 100, 0)));
            assertEquals(List.of(planned.key()), rig.manager.touch(0, 100, 0), "not held, found through the index");
            Rig held = new Rig(ContentLimits.standard());
            held.objects.add(planned);
            held.table.restore(List.of(new ObjectState(planned.key(), true, false, 10, 1L, 0, 100, 0)));
            held.players.add(at(100));
            held.steps(3);
            assertEquals(ActivationState.ACTIVE, held.state("a"));
            assertEquals(List.of(planned.key()), held.manager.touch(0, 100, 0), "held, found through its entry");
        }

        @Test
        @DisplayName("a touch is remembered across a restart: it is in the snapshot a table restores from")
        void persisted() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject object = rig.rock("a", 0, 0, 10);
            rig.table.begin(object);
            rig.manager.touch(0, 100, 0);
            ObjectStateTable restored = new ObjectStateTable(new RecordCap(100));
            restored.restore(rig.table.snapshot());
            assertTrue(restored.get(object.key()).orElseThrow().modified());
        }
    }

    @Nested
    @DisplayName("verifying what an earlier run built")
    class Verify {

        private Rig realized() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 8, 8, 6);
            rig.players.add(at(100));
            rig.steps(10);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            rig.players.set(0, at(50_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 5);
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            return rig;
        }

        @Test
        @DisplayName("after a restart an intact unmodified object is verified, writes nothing, and says it was "
                + "restored from the save")
        void intact() {
            Rig rig = realized();
            int blocks = rig.world.blocks.size();
            rig.manager = rig.newManager(ContentLimits.standard());
            rig.manager.drainEvents();
            rig.players.set(0, at(100));
            rig.step();
            ActivationEvent first = rig.manager.drainEvents().get(0);
            assertEquals(ActivationState.ACTIVATING, first.to());
            assertEquals(ActivationCause.RESTORED_FROM_SAVE, first.cause());
            rig.steps(10);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(0, rig.manager.snapshot().placerTotalPlaced());
            assertTrue(rig.manager.snapshot().placerTotalExamined() > 0, "it did look");
            assertEquals(blocks, rig.world.blocks.size());
            assertEquals(1, rig.table.size(), "no second record, no second object");
        }

        @Test
        @DisplayName("an object being verified is not SIMULATED until the pass finishes: its blocks may be missing "
                + "(review M10)")
        void notSimulatedWhileVerifying() {
            Rig rig = realized();
            rig.world.blocks.clear();
            rig.manager = rig.newManager(limits(32, 50, 512, 65_536));
            rig.players.set(0, at(100));
            rig.steps(3);
            assertEquals(ActivationState.ACTIVATING, rig.state("a"), "verifying");
            assertTrue(rig.table.get(key("a")).orElseThrow().realized(), "its record still says realized");
            assertFalse(rig.manager.simulated(key("a")), "but its blocks are not all there");
            rig.steps(60);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertTrue(rig.manager.simulated(key("a")));
        }

        @Test
        @DisplayName("an object whose chunks a crash lost is rebuilt by the verification, air only")
        void lostChunks() {
            Rig rig = realized();
            int blocks = rig.world.blocks.size();
            rig.world.blocks.clear();
            rig.manager = rig.newManager(ContentLimits.standard());
            rig.players.set(0, at(100));
            rig.steps(10);
            assertEquals(blocks, rig.world.blocks.size());
            assertEquals(blocks, rig.manager.snapshot().placerTotalPlaced());
        }

        /** A rock four chunks across, built and let go, as after a clean run. */
        private Rig realizedLarge() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 24, 24, 20);
            rig.players.add(at(100));
            rig.steps(60);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            rig.players.set(0, at(50_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 5);
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            return rig;
        }

        private int forgetChunk(Rig rig, int chunkX, int chunkZ) {
            int before = rig.world.blocks.size();
            rig.world.blocks.keySet().removeIf(packed -> {
                int x = (int) ((packed >> 38) & 0x3FFFFFF);
                int z = (int) (packed & 0x3FFFFFF);
                return Math.floorDiv(x, 16) == chunkX && Math.floorDiv(z, 16) == chunkZ;
            });
            return before - rig.world.blocks.size();
        }

        @Test
        @DisplayName("a crash after a right-click does not lose the object: touched, then a chunk lost, the chunk "
                + "is refilled after the restart, without loot and without writing anything else (review I2)")
        void aTouchedObjectLosesNoChunk() {
            Rig rig = realizedLarge();
            int blocks = rig.world.blocks.size();
            assertEquals(List.of(key("a")), rig.manager.touch(24, 100, 24));
            int lost = forgetChunk(rig, 1, 1);
            assertTrue(lost > 500, "a real chunk's worth: " + lost);
            rig.manager = rig.newManager(ContentLimits.standard());
            rig.manager.drainEvents();
            rig.players.set(0, at(100));
            rig.step();
            ActivationEvent first = rig.manager.drainEvents().get(0);
            assertEquals(ActivationState.ACTIVATING, first.to());
            assertEquals(ActivationCause.RESTORED_FROM_SAVE, first.cause());
            assertTrue(first.detail().contains("touched"), first.detail());
            assertFalse(rig.manager.simulated(key("a")), "not told SIMULATED while its blocks may be missing");
            rig.steps(80);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(blocks, rig.world.blocks.size(), "the lost chunk is back");
            assertEquals(lost, rig.manager.snapshot().placerTotalPlaced(), "and nothing else was written");
            assertTrue(rig.world.loot.isEmpty());
            assertTrue(rig.manager.simulated(key("a")));
        }

        @Test
        @DisplayName("a repair cut short by the object being let go half way through a lost chunk is finished when "
                + "the object is held again, not mistaken for the player's work (review m3)")
        void aCancelledRepairResumes() {
            Rig rig = realizedLarge();
            int blocks = rig.world.blocks.size();
            rig.manager.touch(24, 100, 24);
            int lost = forgetChunk(rig, 1, 1);
            rig.manager = rig.newManager(limits(32, 20, 512, 65_536));
            rig.players.set(0, at(100));
            int guard = 0;
            while ((rig.world.blocks.size() <= blocks - lost + 50 || rig.world.blocks.size() >= blocks - 50)
                    && guard++ < 3_000) {
                rig.step();
            }
            int partial = rig.world.blocks.size();
            assertTrue(partial > blocks - lost && partial < blocks, "half way through the chunk: " + partial);
            rig.players.set(0, at(50_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 5);
            assertEquals(ActivationState.DISTANT, rig.state("a"), "let go before the repair finished");
            assertTrue(rig.world.blocks.size() < blocks, "the chunk is still partial");

            rig.manager.install(catalog(limits(32, 4_096, 512, 65_536)));
            rig.players.set(0, at(100));
            rig.steps(400);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(blocks, rig.world.blocks.size(), "the second activation finished the chunk");
        }

        @Test
        @DisplayName("a touched object whose every chunk was lost is rebuilt whole")
        void aTouchedObjectLostEntirely() {
            Rig rig = realizedLarge();
            int blocks = rig.world.blocks.size();
            rig.manager.touch(24, 100, 24);
            rig.world.blocks.clear();
            rig.manager = rig.newManager(ContentLimits.standard());
            rig.players.set(0, at(100));
            rig.steps(120);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(blocks, rig.world.blocks.size());
        }

        @Test
        @DisplayName("what a player mined out of a touched object is not refilled by the check, however much of it "
                + "there is, so long as something of its chunk stands")
        void aPlayersDamageStays() {
            Rig rig = realizedLarge();
            rig.manager.touch(24, 100, 24);
            for (int x = 20; x < 28; x++) {
                for (int y = 90; y < 112; y++) {
                    for (int z = 20; z < 28; z++) {
                        rig.world.mine(x, y, z);
                    }
                }
            }
            int standing = rig.world.blocks.size();
            rig.manager = rig.newManager(ContentLimits.standard());
            rig.players.set(0, at(100));
            rig.steps(80);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(standing, rig.world.blocks.size(), "nothing came back");
            assertEquals(0, rig.manager.snapshot().placerTotalPlaced());
            assertTrue(rig.manager.snapshot().placerTotalExamined() > 0, "it did look");
        }

        @Test
        @DisplayName("an object is verified once a run: the second activation does not scan it again")
        void onceARun() {
            Rig rig = realized();
            rig.manager = rig.newManager(ContentLimits.standard());
            rig.players.set(0, at(100));
            rig.steps(10);
            long examined = rig.manager.snapshot().placerTotalExamined();
            assertTrue(examined > 0);
            rig.players.set(0, at(50_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 5);
            rig.players.set(0, at(100));
            rig.steps(10);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(examined, rig.manager.snapshot().placerTotalExamined());
        }
    }

    @Nested
    @DisplayName("tickets")
    class Tickets {

        @Test
        @DisplayName("held chunks are the sum of the held objects' footprints, and a released object is never "
                + "renewed again")
        void renewalsStopOnRelease() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 8, 8, 6);
            rig.rock("b", 2_008, 8, 20);
            rig.players.add(at(100));
            rig.players.add(at(2_100));
            rig.steps(5);
            ChunkRect a = ChunkRect.around(8, 8, 6);
            ChunkRect b = ChunkRect.around(2_008, 8, 20);
            assertEquals(a.count() + b.count(), rig.manager.snapshot().ticketedChunks());
            long chunkOfA = FakeRealizationWorld.chunkKey(0, 0);
            assertTrue(rig.world.renewals.containsKey(chunkOfA));
            rig.players.set(0, at(50_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 2);
            assertEquals(ActivationState.DISTANT, rig.state("a"));
            rig.world.renewals.clear();
            rig.steps(100);
            assertFalse(rig.world.renewals.containsKey(chunkOfA), "a was renewed after it was released");
            assertEquals(b.count(), rig.manager.snapshot().ticketedChunks());
        }

        @Test
        @DisplayName("every chunk of the footprint is renewed about once a second, and the first renewal is on "
                + "the tick of admission")
        void cadence() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 8, 8, 6);
            rig.players.add(at(100));
            rig.step();
            assertTrue(rig.world.renewals.containsKey(FakeRealizationWorld.chunkKey(0, 0)));
            rig.steps(199);
            int renewals = rig.world.renewals.get(FakeRealizationWorld.chunkKey(0, 0));
            assertTrue(renewals >= 10 && renewals <= 11, "200 ticks gave " + renewals);
        }

        @Test
        @DisplayName("a deferred object holds no tickets")
        void deferredHoldsNone() {
            Rig rig = new Rig(limits(1, 2_048, 512, 65_536));
            rig.rock("a", 8, 8, 6);
            rig.rock("b", 2_008, 8, 6);
            rig.players.add(at(100));
            rig.players.add(at(2_100));
            rig.steps(5);
            assertEquals(ActivationState.DEFERRED, rig.state("b"));
            assertEquals(0, rig.view("b").orElseThrow().chunks());
            assertFalse(rig.world.renewals.containsKey(FakeRealizationWorld.chunkKey(125, 0)));
        }
    }

    @Nested
    @DisplayName("identity and events")
    class Identity {

        @Test
        @DisplayName("approach, retreat, restart and approach again: the same key and the same realized radius, "
                + "built once")
        void sameKeyThroughout() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject object = rig.rock("a", 8, 8, 20);
            rig.players.add(at(100));
            rig.steps(30);
            int blocks = rig.world.blocks.size();
            rig.players.set(0, at(50_000));
            rig.steps(ActivationPolicy.GRACE_TICKS + 5);
            ObjectStateTable restored = new ObjectStateTable(new RecordCap(1_000));
            restored.restore(rig.table.snapshot());
            ActivationManager reborn = new ActivationManager((at, radius) -> rig.objects.stream()
                    .filter(o -> o.position().distanceTo(at) <= radius + o.radiusMetres()).toList(), restored,
                    Blueprints::of);
            reborn.install(catalog(ContentLimits.standard()));
            rig.players.set(0, at(100));
            for (int i = 0; i < 30; i++) {
                rig.now++;
                reborn.update(rig.now, rig.players, rig.hulls, rig.world);
                reborn.advance(rig.now, KeepOut.of(rig.players, rig.hulls), rig.world);
            }
            assertEquals(1, reborn.snapshot().entries().size());
            assertEquals(object.key(), reborn.snapshot().entries().get(0).key());
            assertEquals(20, restored.get(object.key()).orElseThrow().radiusMetres());
            assertEquals(blocks, rig.world.blocks.size(), "nothing was built twice");
        }

        @Test
        @DisplayName("events are drained once, and the recent list is bounded")
        void eventsAreBounded() {
            Rig rig = new Rig(ContentLimits.standard());
            rig.rock("a", 8, 8, 6);
            for (int cycle = 0; cycle < 60; cycle++) {
                rig.players.clear();
                rig.players.add(at(100));
                rig.steps(2);
                rig.players.clear();
                rig.players.add(at(50_000));
                rig.steps(ActivationPolicy.GRACE_TICKS + 1);
            }
            ActivationSnapshot snapshot = rig.manager.snapshot();
            assertTrue(snapshot.recentEvents().size() <= 64, "recent: " + snapshot.recentEvents().size());
            List<ActivationEvent> drained = rig.manager.drainEvents();
            assertFalse(drained.isEmpty());
            assertTrue(drained.size() <= 1_024);
            assertEquals(List.of(), rig.manager.drainEvents());
        }
    }

    @Nested
    @DisplayName("the band and the dimension")
    class BandAndDimension {

        @Test
        @DisplayName("a generation 2 object is deferred, and nothing is written, in a dimension that does not hold "
                + "its band")
        void aBandTheDimensionDoesNotHoldIsDeferred() {
            Rig rig = new Rig(ContentLimits.standard(), SlabBand.G2);
            rig.world.setRange(-64, 320);
            rig.rock("a", 0, 0, 20);
            rig.players.add(at(150));
            rig.steps(5);
            assertEquals(ActivationState.DEFERRED, rig.state("a"));
            assertEquals(ActivationCause.BAND_NOT_IN_DIMENSION, rig.cause("a"));
            assertEquals(0, rig.world.blocks.size());
            assertEquals(List.of(), rig.world.violations);
        }

        @Test
        @DisplayName("the same object is built where the dimension holds the band, including above y 319")
        void aBandTheDimensionHoldsIsBuilt() {
            Rig rig = new Rig(ContentLimits.standard(), SlabBand.G2);
            rig.world.setRange(-384, 640);
            rig.rockAt("high", 0, 500, 0, 20);
            rig.players.add(new WorldPoint(150.5, 500.5, 0.5));
            rig.steps(30);
            assertEquals(ActivationState.ACTIVE, rig.state("high"));
            assertTrue(rig.world.blocks.size() > 0);
            assertTrue(rig.world.writes.stream().anyMatch(write -> yOf(write) > 319), "blocks above the old top");
            assertEquals(List.of(), rig.world.violations);
        }

        @Test
        @DisplayName("a generation 1 object keeps working on the taller dimension, and nothing it builds goes past "
                + "its own band's top (319) or bottom (-64), though the dimension has room")
        void generationOneOnTheTallerDimension() {
            Rig rig = new Rig(ContentLimits.standard(), SlabBand.G1);
            rig.world.setRange(-384, 640);
            rig.rock("a", 0, 0, 20);
            // Centres the band's own admission would refuse (the objects are put straight into the rig), so the
            // placer's clamp is what keeps their blocks inside the band: each sphere reaches 10 m past an edge.
            rig.rockAt("edge", 0, 310, 0, 20);
            rig.rockAt("floor", 0, -55, 0, 20);
            rig.players.add(at(150));
            rig.players.add(new WorldPoint(150.5, 310.5, 0.5));
            rig.players.add(new WorldPoint(150.5, -55.5, 0.5));
            rig.steps(60);
            assertEquals(ActivationState.ACTIVE, rig.state("a"));
            assertEquals(ActivationState.ACTIVE, rig.state("edge"));
            assertEquals(ActivationState.ACTIVE, rig.state("floor"));
            int highest = rig.world.writes.stream().mapToInt(write -> yOf(write)).max().orElseThrow();
            int lowest = rig.world.writes.stream().mapToInt(write -> yOf(write)).min().orElseThrow();
            assertEquals(319, highest, "the clamp is the band's top and not the dimension's 639");
            assertEquals(-64, lowest, "and its bottom, not the dimension's -384");
        }

        @Test
        @DisplayName("a touched block searches the band's own reach: generation 1 keeps its 514 m, generation "
                + "2 world looks 1,346 m")
        void touchSearchesTheBandsOwnReach() {
            Rig one = new Rig(ContentLimits.standard(), SlabBand.G1);
            one.manager.touch(0, 100, 0);
            assertEquals(128 + 2 + 384, one.lastSearchRadius);
            Rig two = new Rig(ContentLimits.standard(), SlabBand.G2);
            two.manager.touch(0, 100, 0);
            assertEquals(320 + 2 + 1_024, two.lastSearchRadius);
        }

        private int yOf(long[] write) {
            return (int) write[1];
        }
    }

    @Nested
    @DisplayName("a transporter's destination (ADR-0152 Amendment 22)")
    class TransportDestination {

        @Test
        @DisplayName("chosen with nobody near, a derelict is built and held, cause TRANSPORT_DESTINATION; let go, it "
                + "goes into its grace")
        void heldWhileChosen() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject wreck = rig.wreck("w", 0, 0, 20);
            rig.players.add(at(5_000));
            rig.steps(3);
            assertEquals(ActivationState.DISTANT, rig.state("w"));
            assertFalse(rig.manager.ready(key("w")));
            for (int i = 0; i < 60; i++) {
                rig.manager.demandDestination(wreck, rig.now + 2);
                rig.step();
            }
            assertEquals(ActivationState.ACTIVE, rig.state("w"));
            assertEquals(ActivationCause.TRANSPORT_DESTINATION, rig.cause("w"));
            assertTrue(rig.manager.ready(key("w")), "built and resident: a transport may land in it");
            rig.steps(5);
            assertEquals(ActivationState.RELEASING, rig.state("w"), "no longer chosen");
            assertEquals(ActivationCause.GRACE, rig.cause("w"));
        }

        @Test
        @DisplayName("a player near outranks it: the cause stays PLAYER_RANGE")
        void aPlayerFirst() {
            Rig rig = new Rig(ContentLimits.standard());
            SpaceObject wreck = rig.wreck("w", 0, 0, 20);
            rig.players.add(at(150));
            for (int i = 0; i < 60; i++) {
                rig.manager.demandDestination(wreck, rig.now + 2);
                rig.step();
            }
            assertEquals(ActivationCause.PLAYER_RANGE, rig.cause("w"));
        }

        @Test
        @DisplayName("not ready while it is still being built")
        void notReadyWhileBuilding() {
            Rig rig = new Rig(limits(32, 50, 512, 65_536));
            SpaceObject wreck = rig.wreck("w", 0, 0, 26);
            rig.manager.demandDestination(wreck, rig.now + 1_000);
            rig.steps(2);
            assertEquals(ActivationState.ACTIVATING, rig.state("w"));
            assertFalse(rig.manager.ready(key("w")));
        }
    }
}
