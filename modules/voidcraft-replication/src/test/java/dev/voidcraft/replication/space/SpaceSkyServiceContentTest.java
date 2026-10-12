package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.space.SectorActivity;
import dev.voidcraft.domain.space.SectorPolicy;
import dev.voidcraft.domain.space.ShipRelocationPort;
import dev.voidcraft.domain.space.SpaceTransitionPipeline;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceTransition;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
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
 * ADR-0109 D3 and D8 at the service: a content pack applied over a saved registry without losing
 * anything, a pinned generation, and a reload that is validated before it is swapped in.
 */
class SpaceSkyServiceContentTest {

    private static final CelestialKey SOL = SolSeed.SOL;
    private static final CelestialKey MARS = new CelestialKey("voidcraft", "sol/mars");
    private static final CelestialKey LEGACY = new CelestialKey("voidcraft", "sol/legacy");
    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");
    private static final CelestialKey CRADLE = new CelestialKey("voidcraft", "cradle");
    private static final CelestialKey FIRST = new CelestialKey("voidcraft", "first_rock");
    private static final CelestialKey SECOND = new CelestialKey("voidcraft", "second_rock");
    private static final ActorKey WATCHER = quietObserver();
    private static final WorldPoint IN_THE_CRADLE = new WorldPoint(150_000, 128.5, 0.5);
    private static final SpaceSkyService.ObjectsPin PIN =
            new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1, true);

    private SpaceSkyService service;

    /**
     * An observer whose refresh bucket does not turn in the first ticks of a test, so that "nothing
     * changed, nothing is sent" is about the content and not about where the bucket happens to fall.
     */
    private static ActorKey quietObserver() {
        long key = 1;
        while (SkyProjector.phaseOf(new ActorKey(key), SpaceSkyService.REFRESH_INTERVAL_TICKS) > 20) {
            key++;
        }
        return new ActorKey(key);
    }

    private static TickStamp at(long tick) {
        return new TickStamp(tick);
    }

    private static CelestialBody mars() {
        return CelestialBody.orbiting(MARS, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 227_939_200_000L, 45_000L, 20_000L), 3_389_500L);
    }

    private static CelestialBody legacy() {
        return CelestialBody.orbiting(LEGACY, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 100_000_000_000L, 10_000L, 0L), 1_000_000L);
    }

    private static ContentType rock() {
        return new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                OptionalLong.empty());
    }

    private static CuratedObject firstRock() {
        return new CuratedObject(FIRST, ROCK, 150_300, 128, -200, 24);
    }

    private static ContentContents pack(List<CelestialBody> bodies, List<CuratedObject> curated) {
        return new ContentContents(List.of(SolSeed.SYSTEM), bodies,
                Map.of(SolSeed.EARTH.key(), SkyAppearance.OCEAN_BLUE), List.of(rock()),
                List.of(new DiscRegion(CRADLE, 150_000, 0, 3_000)),
                List.of(new Distribution(new CelestialKey("voidcraft", "cradle_rocks"), CRADLE, ROCK, 500, 2, 11L)),
                curated, ContentTuning.none(), ContentLimits.standard());
    }

    private static ContentContents packWithCuratedAt(long y) {
        return pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()), List.of(firstRock(),
                new CuratedObject(new CelestialKey("voidcraft", "high_rock"), ROCK, 150_300, y, -200, 24)));
    }

    private static ContentContents fullPack() {
        return pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()), List.of(firstRock()));
    }

    /**
     * A 25 km belt with twenty distributions of one rock type, so that an observer inside it has far more
     * rocks in range than the per-observer cap and every sky it is sent is as large as the cap allows.
     */
    private static ContentContents crowdedBelt() {
        CelestialKey belt = new CelestialKey("voidcraft", "belt");
        List<Distribution> distributions = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            distributions.add(new Distribution(new CelestialKey("voidcraft", "rocks_" + i), belt, ROCK, 350, 1,
                    100L + i));
        }
        return new ContentContents(List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(),
                List.of(rock()), List.of(new DiscRegion(belt, 3_600_000, 0, 25_000)), distributions, List.of(),
                ContentTuning.none(), ContentLimits.standard());
    }

    @BeforeEach
    void setUp() {
        service = SpaceSkyService.standard();
    }

    private static List<CelestialKey> keys(SkyProjection sky) {
        return sky.bodies().stream().map(CelestialProjection::key).toList();
    }

    @Nested
    @DisplayName("upgrade (Review Focus 4)")
    class Upgrade {

        @Test
        @DisplayName("a saved world with Sol, Earth, a saved-only body and an interrupted transition boots, "
                + "and the pack adds to it")
        void existingWorldKeepsEverything() {
            SectorActivity residency = new SectorActivity(dev.voidcraft.model.space.SectorLayout.standard(),
                    SectorPolicy.standard());
            residency.placeShip(new ShipKey(9), new WorldPoint(1_000, 64, 1_000), at(5));
            SpaceTransitionPipeline before = new SpaceTransitionPipeline(
                    dev.voidcraft.model.space.SectorLayout.standard(), residency, ShipRelocationPort.unsupported(),
                    new BoundedCausalJournal(CausalJournalLimits.patrol()));
            SpaceTransition prepared = before.prepare(new ShipKey(9), new WorldPoint(2_000_000, 64, 0), at(5))
                    .orElseThrow();
            SpaceContents saved = new SpaceContents(List.of(SolSeed.SYSTEM),
                    List.of(SolSeed.SUN, SolSeed.EARTH, legacy()), List.of(prepared));

            SpaceSkyService.BootReport boot = service.boot(Optional.of(saved), at(100));
            assertEquals(List.of(prepared.id()), boot.recovery().rolledBack());
            // Recovery rolls the interrupted transition back and prunes it (ADR-0025 D8), so none is left to
            // carry across the pack. A review found the old assertion compared two empty lists and said
            // nothing; this one says what is true: it is gone, and applying the pack does not revive it.
            assertEquals(List.of(), service.contents().transitions(), "boot leaves no unsettled transition");
            long revisionBefore = service.registryRevision();

            SpaceSkyService.ContentReport report = service.applyContent(fullPack(), PIN, List.of(), List.of(),
                    List.of(), at(100));

            assertTrue(report.applied());
            assertEquals(List.of(), report.refusals());
            SpaceContents after = service.contents();
            assertEquals(List.of(SolSeed.SYSTEM), after.systems(), "Sol must be registered exactly once");
            assertEquals(List.of(SOL, SolSeed.EARTH.key(), MARS, LEGACY),
                    after.bodies().stream().map(CelestialBody::key).toList(),
                    "the pack's bodies, then the saved-only one, each exactly once");
            assertTrue(after.bodies().contains(legacy()), "the saved-only body must survive the upgrade");
            assertEquals(List.of(), after.transitions(), "applying the pack must not revive a rolled-back transition");
            assertTrue(service.registryRevision() > revisionBefore);
        }

        @Test
        @DisplayName("a curated object may not take the key of a saved-only body the world kept")
        void savedOnlyKeyIsReserved() {
            SpaceContents saved = new SpaceContents(List.of(SolSeed.SYSTEM),
                    List.of(SolSeed.SUN, SolSeed.EARTH, legacy()), List.of());
            service.boot(Optional.of(saved), at(100));

            ContentContents clash = pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()),
                    List.of(new CuratedObject(LEGACY, ROCK, 150_300, 128, -200, 24)));
            SpaceSkyService.ContentReport report = service.applyContent(clash, PIN, List.of(), List.of(), List.of(),
                    at(100));

            assertTrue(report.refusals().stream().anyMatch(refusal -> refusal.code() == SpaceFaultCode.DUPLICATE_KEY
                    && refusal.key().equals(LEGACY)), report.refusals().toString());
            assertTrue(service.catalog().orElseThrow().curated().isEmpty());
            assertTrue(service.contents().bodies().contains(legacy()), "the saved-only body is untouched");
        }

        @Test
        @DisplayName("a body the pack declares replaces the saved one with the same key")
        void packWins() {
            CelestialBody bigger = CelestialBody.orbiting(SolSeed.EARTH.key(), CelestialKind.PLANET, SOL,
                    OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 7_000_000L);
            service.boot(Optional.of(new SpaceContents(List.of(SolSeed.SYSTEM),
                    List.of(SolSeed.SUN, SolSeed.EARTH), List.of())), at(0));
            service.applyContent(pack(List.of(SolSeed.SUN, bigger), List.of()), PIN, List.of(), List.of(), List.of(),
                    at(0));
            assertTrue(service.contents().bodies().contains(bigger));
            assertFalse(service.contents().bodies().contains(SolSeed.EARTH));
        }

        @Test
        @DisplayName("a fresh world is seeded with Sol and then has the pack applied once, not twice")
        void freshWorld() {
            service.boot(Optional.empty(), at(0));
            service.applyContent(fullPack(), PIN, List.of(), List.of(), List.of(), at(0));
            assertEquals(List.of(SolSeed.SYSTEM), service.contents().systems());
            assertEquals(List.of(SOL, SolSeed.EARTH.key(), MARS),
                    service.contents().bodies().stream().map(CelestialBody::key).toList());
        }

        @Test
        @DisplayName("content cannot be applied before boot, or twice")
        void orderIsEnforced() {
            assertThrows(IllegalStateException.class, () -> service.applyContent(fullPack(), PIN, List.of(),
                    List.of(), List.of(), at(0)));
            service.boot(Optional.empty(), at(0));
            service.applyContent(fullPack(), PIN, List.of(), List.of(), List.of(), at(0));
            assertThrows(IllegalStateException.class, () -> service.applyContent(fullPack(), PIN, List.of(),
                    List.of(), List.of(), at(1)));
        }
    }

    @Nested
    @DisplayName("the pinned generation")
    class Pin {

        @BeforeEach
        void boot() {
            service.boot(Optional.empty(), at(0));
        }

        @Test
        @DisplayName("generation 1 enables procedural content and is reported")
        void supported() {
            SpaceSkyService.ContentReport report = service.applyContent(fullPack(), PIN, List.of(), List.of(),
                    List.of(), at(0));
            assertTrue(report.proceduralEnabled());
            assertEquals(ObjectGeneration.G1, report.generation());
            assertTrue(report.addressableObjects() > 0);
            assertNotEquals(0L, report.fingerprint());
        }

        @Test
        @DisplayName("an unimplemented generation disables procedural content, keeps curated, and says so")
        void unsupported() {
            SpaceSkyService.ContentReport report =
                    service.applyContent(fullPack(), new SpaceSkyService.ObjectsPin(42L, 99, true), List.of(),
                            List.of(), List.of(), at(0));
            assertTrue(report.applied());
            assertFalse(report.proceduralEnabled());
            assertEquals(99, report.generation());
            assertTrue(report.refusals().stream()
                    .anyMatch(refusal -> refusal.code() == SpaceFaultCode.GENERATION_UNSUPPORTED));

            SkyProjection sky = service.observe(WATCHER, IN_THE_CRADLE, at(1), Optional.empty()).orElseThrow();
            List<CelestialProjection> asteroids = sky.bodies().stream()
                    .filter(body -> body.kind() == CelestialKind.ASTEROID).toList();
            assertEquals(List.of(FIRST), asteroids.stream().map(CelestialProjection::key).toList(),
                    "only the curated rock appears when no generation can plan the rest");
        }

        @Test
        @DisplayName("with generation 1 the same observer is told about many more rocks")
        void supportedTellsAboutMany() {
            service.applyContent(fullPack(), PIN, List.of(), List.of(), List.of(), at(0));
            SkyProjection sky = service.observe(WATCHER, IN_THE_CRADLE, at(1), Optional.empty()).orElseThrow();
            long asteroids = sky.bodies().stream().filter(body -> body.kind() == CelestialKind.ASTEROID).count();
            assertTrue(asteroids > 10, "only " + asteroids + " asteroids");
            assertTrue(keys(sky).contains(FIRST));
        }
    }

    @Nested
    @DisplayName("appearance")
    class Appearance {

        @Test
        @DisplayName("a body the pack names gets that look, and an unnamed one its kind's default")
        void lookComesFromThePack() {
            service.boot(Optional.empty(), at(0));
            service.applyContent(fullPack(), PIN, List.of(), List.of(), List.of(), at(0));
            SkyProjection sky = service.observe(WATCHER, new WorldPoint(100_000, 0, 0), at(1),
                    Optional.empty()).orElseThrow();
            CelestialProjection earth = sky.bodies().stream()
                    .filter(body -> body.key().equals(SolSeed.EARTH.key())).findFirst().orElseThrow();
            CelestialProjection sun = sky.bodies().stream()
                    .filter(body -> body.key().equals(SOL)).findFirst().orElseThrow();
            assertEquals(SkyAppearance.OCEAN_BLUE, earth.appearance());
            assertEquals(SkyAppearance.STAR_YELLOW, sun.appearance());
        }
    }

    @Nested
    @DisplayName("reload")
    class Reload {

        @BeforeEach
        void boot() {
            service.boot(Optional.empty(), at(0));
            service.applyContent(fullPack(), PIN, List.of(), List.of(), List.of(), at(0));
        }

        @Test
        @DisplayName("reload before apply is refused")
        void beforeApply() {
            SpaceSkyService fresh = SpaceSkyService.standard();
            fresh.boot(Optional.empty(), at(0));
            assertThrows(IllegalStateException.class, () -> fresh.reloadContent(fullPack(), fullPack(), 0, at(1)));
        }

        @Test
        @DisplayName("a valid reload bumps the content revision and resends to an observer who was up to date")
        void validReload() {
            SkyProjection first = service.observe(WATCHER, IN_THE_CRADLE, at(1), Optional.empty()).orElseThrow();
            assertFalse(keys(first).contains(SECOND));
            assertEquals(Optional.empty(), service.observe(WATCHER, IN_THE_CRADLE, at(2), Optional.empty()),
                    "nothing changed, so nothing is sent");
            long contentBefore = service.contentRevision();

            ContentContents withSecond = pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()),
                    List.of(firstRock(), new CuratedObject(SECOND, ROCK, 150_100, 128, 100, 10)));
            SpaceSkyService.ContentReport report = service.reloadContent(withSecond, withSecond, 0, at(3));

            assertTrue(report.applied());
            assertTrue(service.contentRevision() > contentBefore);
            SkyProjection resent = service.observe(WATCHER, IN_THE_CRADLE, at(4), Optional.empty()).orElseThrow();
            assertTrue(keys(resent).contains(SECOND), "the reload must reach an already up-to-date observer");
        }

        @Test
        @DisplayName("a reload keeps the pin, so a rock keeps its key across it")
        void reloadKeepsThePin() {
            SkyProjection before = service.observe(WATCHER, IN_THE_CRADLE, at(1), Optional.empty()).orElseThrow();
            service.reloadContent(fullPack(), fullPack(), 0, at(2));
            service.leave(WATCHER, at(2));
            SkyProjection after = service.observe(WATCHER, IN_THE_CRADLE, at(1), Optional.empty()).orElseThrow();
            assertEquals(before.bodies(), after.bodies());
        }

        @Test
        @DisplayName("a reload that admits nothing it declared changes nothing at all")
        void admitsNothing() {
            ContentCatalog catalogBefore = service.catalog().orElseThrow();
            long contentBefore = service.contentRevision();
            long registryBefore = service.registryRevision();
            ContentContents hopeless = new ContentContents(List.of(), List.of(), Map.of(), List.of(), List.of(),
                    List.of(new Distribution(new CelestialKey("voidcraft", "orphan"),
                            new CelestialKey("voidcraft", "no"), new CelestialKey("voidcraft", "no_type"), 500, 2, 1L)),
                    List.of(), ContentTuning.none(), ContentLimits.standard());

            SpaceSkyService.ContentReport report = service.reloadContent(hopeless, hopeless, 0, at(5));

            assertFalse(report.applied());
            assertTrue(report.refusals().stream().anyMatch(r -> r.code() == SpaceFaultCode.UNKNOWN_REGION));
            assertSame(catalogBefore, service.catalog().orElseThrow());
            assertEquals(contentBefore, service.contentRevision());
            assertEquals(registryBefore, service.registryRevision());
        }

        /**
         * What production hands the service: the operator's file laid over the pack. The pack's own
         * elements are always admitted, which is why the guard must count the operator's alone.
         */
        private ContentContents laid(ContentContents operator) {
            ContentContents base = fullPack();
            List<Distribution> distributions = new java.util.ArrayList<>(base.distributions());
            distributions.addAll(operator.distributions());
            List<DiscRegion> regions = new java.util.ArrayList<>(base.regions());
            regions.addAll(operator.regions());
            List<CuratedObject> curated = new java.util.ArrayList<>(base.curated());
            curated.addAll(operator.curated());
            return new ContentContents(base.systems(), base.bodies(), base.appearances(), base.types(), regions,
                    distributions, curated, base.tuning(), base.limits());
        }

        private ContentContents operatorFile(List<DiscRegion> regions, List<Distribution> distributions) {
            return new ContentContents(List.of(), List.of(), Map.of(), List.of(), regions, distributions, List.of(),
                    ContentTuning.none(), ContentLimits.standard());
        }

        @Test
        @DisplayName("an operator file whose every element is refused changes nothing, though the pack under "
                + "it is fine")
        void typoedOperatorFileChangesNothing() {
            // A review found the guard counted the pack's own elements, which are always admitted, so
            // it could never fire: a typo in the only distribution of an operator file wiped the
            // operator's previous fields from every player's sky.
            DiscRegion field = new DiscRegion(new CelestialKey("op", "field"), 160_000, 0, 2_000);
            Distribution rocks = new Distribution(new CelestialKey("op", "rocks"), field.key(), ROCK, 500, 2, 7L);
            ContentContents operator = operatorFile(List.of(field), List.of(rocks));
            service.reloadContent(laid(operator), operator, 0, at(4));
            ContentCatalog withField = service.catalog().orElseThrow();
            assertTrue(withField.region(field.key()).isPresent(), "the fixture's first reload should apply");
            long contentBefore = service.contentRevision();
            long registryBefore = service.registryRevision();

            Distribution typoed = new Distribution(rocks.key(), new CelestialKey("op", "feild"), ROCK, 500, 2, 7L);
            ContentContents mistaken = operatorFile(List.of(), List.of(typoed));
            SpaceSkyService.ContentReport report = service.reloadContent(laid(mistaken), mistaken, 0, at(5));

            assertFalse(report.applied(), "everything the operator declared was refused");
            assertTrue(report.refusals().stream().anyMatch(r -> r.code() == SpaceFaultCode.UNKNOWN_REGION));
            assertSame(withField, service.catalog().orElseThrow(), "op:field must survive an operator's typo");
            assertEquals(contentBefore, service.contentRevision());
            assertEquals(registryBefore, service.registryRevision());
        }

        @Test
        @DisplayName("a file whose every element the parser dropped is a mistake, not an empty file")
        void droppedElementsAreNotAnEmptyFile() {
            // The second review found the guard read 'declared nothing' when the parser had dropped every
            // element (ids without a namespace, a radius of zero), so one systematic typo applied an empty
            // file and wiped the operator's fields while the command said 'content reloaded'.
            DiscRegion field = new DiscRegion(new CelestialKey("op", "field"), 160_000, 0, 2_000);
            Distribution rocks = new Distribution(new CelestialKey("op", "rocks"), field.key(), ROCK, 500, 2, 7L);
            ContentContents operator = operatorFile(List.of(field), List.of(rocks));
            service.reloadContent(laid(operator), operator, 0, at(4));
            ContentCatalog withField = service.catalog().orElseThrow();
            assertTrue(withField.region(field.key()).isPresent(), "the fixture's first reload should apply");
            long contentBefore = service.contentRevision();

            ContentContents nothingBuilt = operatorFile(List.of(), List.of());
            SpaceSkyService.ContentReport mistaken = service.reloadContent(laid(nothingBuilt), nothingBuilt, 2, at(5));

            assertFalse(mistaken.applied(), "the operator declared two elements and none survived parsing");
            assertSame(withField, service.catalog().orElseThrow());
            assertEquals(contentBefore, service.contentRevision());

            SpaceSkyService.ContentReport deleted = service.reloadContent(laid(nothingBuilt), nothingBuilt, 0, at(6));
            assertTrue(deleted.applied(), "an empty file, with nothing dropped, still returns to the pack");
        }

        @Test
        @DisplayName("an operator file with one good element and one refused applies, and a file that declares "
                + "nothing returns to the pack")
        void goodElementAppliesAndEmptyFileReverts() {
            DiscRegion field = new DiscRegion(new CelestialKey("op", "field"), 160_000, 0, 2_000);
            Distribution good = new Distribution(new CelestialKey("op", "rocks"), field.key(), ROCK, 500, 2, 7L);
            Distribution typoed = new Distribution(new CelestialKey("op", "more"), new CelestialKey("op", "feild"),
                    ROCK, 500, 2, 8L);
            ContentContents operator = operatorFile(List.of(field), List.of(good, typoed));

            SpaceSkyService.ContentReport mixed = service.reloadContent(laid(operator), operator, 0, at(4));
            assertTrue(mixed.applied());
            assertTrue(service.catalog().orElseThrow().region(field.key()).isPresent());

            ContentContents nothing = operatorFile(List.of(), List.of());
            SpaceSkyService.ContentReport reverted = service.reloadContent(laid(nothing), nothing, 0, at(5));
            assertTrue(reverted.applied(), "deleting the operator's file is not a mistake");
            assertTrue(service.catalog().orElseThrow().region(field.key()).isEmpty());
        }

        @Test
        @DisplayName("a partly refused reload applies the valid part and reports the rest")
        void partlyRefused() {
            ContentContents partly = pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()),
                    List.of(firstRock(),
                            new CuratedObject(SECOND, new CelestialKey("voidcraft", "ghost"), 0, 100, 0, 5)));
            SpaceSkyService.ContentReport report = service.reloadContent(partly, partly, 0, at(6));
            assertTrue(report.applied());
            assertEquals(1, report.refusals().size());
            assertEquals(SpaceFaultCode.UNKNOWN_TYPE, report.refusals().get(0).code());
        }
    }

    @Nested
    @DisplayName("diagnostics")
    class Diagnostics {

        @Test
        @DisplayName("contentStats is empty before content is applied and describes it afterwards")
        void stats() {
            service.boot(Optional.empty(), at(0));
            assertEquals(Optional.empty(), service.contentStats());
            service.applyContent(fullPack(), PIN, List.of(), List.of(), List.of(), at(0));
            service.observe(WATCHER, IN_THE_CRADLE, at(1), Optional.empty());
            SpaceSkyService.ContentStats stats = service.contentStats().orElseThrow();
            assertEquals(1, stats.types());
            assertEquals(1, stats.regions());
            assertEquals(1, stats.distributions());
            assertEquals(1, stats.curated());
            assertTrue(stats.proceduralEnabled());
            assertEquals(ObjectGeneration.G1, stats.generation());
            assertTrue(stats.lastCellsVisited() > 0);
            assertTrue(stats.cachedCells() > 0 && stats.cachedCells() <= stats.cacheCapacity());
            assertEquals(stats.cacheMisses(), stats.cachedCells() + 0L);
        }
    }

    @Nested
    @DisplayName("bandwidth while moving (the 32 m resend)")
    class MovingBandwidth {

        @Test
        @DisplayName("a fast observer in a crowded belt stays within the sky's byte budget and the hard 8 KiB/s, "
                + "and is still sent")
        void movementCannotExceedTheBudget() {
            // A review measured the movement resend (every 10 ticks, not every 40) at up to 2.4 times
            // ADR-0003 D5's mean while the only bandwidth test divided by the refresh interval and so
            // could not see it. This one flies 100 m/s through a belt for two minutes and counts bytes.
            service.boot(Optional.empty(), at(0));
            service.applyContent(crowdedBelt(), PIN, List.of(), List.of(), List.of(), at(0));
            ActorKey pilot = new ActorKey(77);
            int seconds = 120;
            long ticks = seconds * 20L;
            long bytes = 0;
            int sends = 0;
            int largest = 0;
            for (long tick = 0; tick < ticks; tick++) {
                WorldPoint where = new WorldPoint(3_594_000 + 5.0 * tick, 150, 0);
                Optional<SkyProjection> sky = service.observe(pilot, where, at(tick), Optional.empty());
                if (sky.isPresent()) {
                    int size = SkyProjectionCodec.encodedBytes(sky.get());
                    bytes += size;
                    largest = Math.max(largest, size);
                    sends++;
                }
            }
            assertTrue(largest > 3_000, "the fixture should send a large sky, the largest was " + largest);
            // A token bucket's guarantee: the burst it starts with, the rate over the window, and one send
            // that was larger than the one before it.
            double bound = 2 * SkyProjector.BURST_BYTES + SkyProjector.SKY_BYTES_PER_TICK * ticks;
            assertTrue(bytes <= bound, "sent " + bytes + " bytes in " + seconds + " s; the budget allows " + bound);
            assertTrue(bytes / (double) seconds <= 8 * 1024,
                    "the sky used " + bytes / (double) seconds + " B/s, over ADR-0003 D5's hard 8 KiB/s");
            assertTrue(sends >= seconds / 2, "a moving observer must still be sent a sky, got " + sends + " sends");
        }
    }

    @Nested
    @DisplayName("the byte budget survives leaving the envelope")
    class BudgetAcrossTheEdge {

        @Test
        @DisplayName("an observer who keeps stepping out of the dimension and back cannot reset their budget")
        void envelopeExitDoesNotRefill() {
            // The second review found leaving the envelope forgot the whole bucket, so alternating across
            // the edge next to a dense belt was sent a full sky on every re-entry.
            CelestialKey belt = new CelestialKey("voidcraft", "edge_belt");
            List<Distribution> distributions = new java.util.ArrayList<>();
            for (int i = 0; i < 20; i++) {
                distributions.add(new Distribution(new CelestialKey("voidcraft", "rocks_" + i), belt, ROCK, 350, 1,
                        100L + i));
            }
            ContentContents nearTheEdge = new ContentContents(List.of(SolSeed.SYSTEM),
                    List.of(SolSeed.SUN, SolSeed.EARTH), Map.of(), List.of(rock()),
                    List.of(new DiscRegion(belt, 6_495_000, 0, 4_500)), distributions, List.of(),
                    ContentTuning.none(), ContentLimits.standard());
            service.boot(Optional.empty(), at(0));
            service.applyContent(nearTheEdge, PIN, List.of(), List.of(), List.of(), at(0));
            ActorKey pilot = new ActorKey(31);
            int seconds = 10;
            long ticks = seconds * 20L;
            long bytes = 0;
            int largest = 0;
            for (long tick = 0; tick < ticks; tick++) {
                WorldPoint where = new WorldPoint(tick % 2 == 0 ? 6_499_990 : 6_500_010, 150, 0);
                Optional<SkyProjection> sky = service.observe(pilot, where, at(tick), Optional.empty());
                if (sky.isPresent()) {
                    int size = SkyProjectionCodec.encodedBytes(sky.get());
                    bytes += size;
                    largest = Math.max(largest, size);
                }
            }
            assertTrue(largest > 3_000, "the fixture should send a large sky, the largest was " + largest);
            double bound = 2 * SkyProjector.BURST_BYTES + SkyProjector.SKY_BYTES_PER_TICK * ticks;
            assertTrue(bytes <= bound, "sent " + bytes + " bytes in " + seconds + " s; the budget allows " + bound);
        }
    }

    @Nested
    @DisplayName("looking around (the diagnostics' source of truth)")
    class Around {

        @BeforeEach
        void run() {
            service.boot(Optional.empty(), at(0));
            service.applyContent(fullPack(), PIN, List.of(), List.of(), List.of(), at(0));
        }

        @Test
        @DisplayName("nothing is found before content is applied")
        void beforeContent() {
            SpaceSkyService bare = SpaceSkyService.standard();
            bare.boot(Optional.empty(), at(0));
            assertEquals(List.of(), bare.objectsNear(IN_THE_CRADLE, 500, 50, 1L, Optional.empty(),
                    Optional.empty()).objects());
            assertEquals(List.of("space content is not running"), bare.inspect(FIRST, IN_THE_CRADLE, 1L));
        }

        @Test
        @DisplayName("objects come nearest first, within the radius, each with its LOD and why it is or is not told")
        void nearestFirst() {
            List<SpaceSkyService.NearbyObject> near = service.objectsNear(IN_THE_CRADLE, 1_000, 500, 1L,
                    Optional.empty(), Optional.empty()).objects();
            assertTrue(near.size() > 5, "found " + near.size());
            for (int i = 0; i < near.size(); i++) {
                assertTrue(near.get(i).distanceMetres() <= 1_000);
                assertTrue(i == 0 || near.get(i - 1).distanceMetres() <= near.get(i).distanceMetres());
                assertTrue(near.get(i).angularRadiusRadians() > 0);
                assertFalse(near.get(i).note().isBlank());
            }
            assertTrue(near.stream().anyMatch(object -> object.key().equals(FIRST)));
        }

        @Test
        @DisplayName("what it calls told is exactly what the observer's sky holds")
        void toldMatchesTheSky() {
            Set<CelestialKey> inTheSky = service.observe(WATCHER, IN_THE_CRADLE, at(1),
                    Optional.empty()).orElseThrow().bodies().stream()
                    .filter(body -> body.kind() == CelestialKind.ASTEROID).map(CelestialProjection::key)
                    .collect(java.util.stream.Collectors.toSet());
            Set<CelestialKey> reportedTold = service.objectsNear(IN_THE_CRADLE, 4_000, 5_000, 1L, Optional.empty(),
                    Optional.empty()).objects().stream()
                    .filter(SpaceSkyService.NearbyObject::projected).map(SpaceSkyService.NearbyObject::key)
                    .collect(java.util.stream.Collectors.toSet());
            assertFalse(inTheSky.isEmpty());
            assertEquals(inTheSky, reportedTold);
        }

        @Test
        @DisplayName("an object past its type's range is reported as not told, with the range as the reason")
        void beyondRange() {
            SpaceSkyService.NearbyObject far = service
                    .objectsNear(new WorldPoint(146_000, 128.5, 0.5), 8_000, 5_000, 1L, Optional.empty(),
                            Optional.empty()).objects().stream()
                    .filter(object -> object.key().equals(FIRST)).findFirst().orElseThrow();
            assertFalse(far.projected());
            assertTrue(far.note().contains("4000"), far.note());
        }

        @Test
        @DisplayName("the listing is fair across distributions, nearest first, and says when it ran out of cells")
        void listingSharesTheBudget() {
            // A review of the diagnostics found their own walk shared one budget row by row, so a long
            // list could silently omit whole distributions. It now uses the interest's ring walk.
            SpaceSkyService busy = SpaceSkyService.standard();
            busy.boot(Optional.empty(), at(0));
            busy.applyContent(crowdedBelt(), PIN, List.of(), List.of(), List.of(), at(0));

            SpaceSkyService.NearbyReport report = busy.objectsNear(new WorldPoint(3_600_000, 150, 0), 4_000, 5_000,
                    1L, Optional.empty(), Optional.empty());

            assertTrue(report.incomplete(), "20 windows of about 289 cells pass the 4,096 budget");
            Set<String> distributionsSeen = report.objects().stream()
                    .filter(object -> object.distanceMetres() <= 1_000.0)
                    .map(object -> object.key().path().substring(0, object.key().path().indexOf('/')))
                    .collect(java.util.stream.Collectors.toSet());
            assertEquals(20, distributionsSeen.size(), "each distribution's nearby rocks should be listed");
            for (int i = 1; i < report.objects().size(); i++) {
                assertTrue(report.objects().get(i - 1).distanceMetres() <= report.objects().get(i).distanceMetres());
            }
            assertFalse(service.objectsNear(IN_THE_CRADLE, 1_000, 500, 1L, Optional.empty(),
                    Optional.empty()).incomplete(),
                    "a small query fits its budget and says so");
        }

        @Test
        @DisplayName("asking for diagnostics does not change the statistics they report")
        void diagnosticsDoNotCountThemselves() {
            service.observe(WATCHER, IN_THE_CRADLE, at(1), Optional.empty());
            SpaceSkyService.ContentStats before = service.contentStats().orElseThrow();

            service.objectsNear(IN_THE_CRADLE, 4_000, 5_000, 1L, Optional.empty(), Optional.empty());
            service.objectsNear(new WorldPoint(146_000, 128.5, 0.5), 8_000, 5_000, 1L, Optional.empty(),
                    Optional.empty());
            service.inspect(FIRST, IN_THE_CRADLE, 1L);

            SpaceSkyService.ContentStats after = service.contentStats().orElseThrow();
            assertEquals(before.cachedCells(), after.cachedCells(), "a diagnostic must not fill the live cache");
            assertEquals(before.cacheHits(), after.cacheHits());
            assertEquals(before.cacheMisses(), after.cacheMisses());
            assertEquals(before.lastCellsVisited(), after.lastCellsVisited());
            assertEquals(before.cellCapHits(), after.cellCapHits());
            assertEquals(before.contentRevision(), after.contentRevision());
        }

        @Test
        @DisplayName("asking for diagnostics before anyone has looked leaves the cache empty")
        void diagnosticsDoNotFillAnEmptyCache() {
            // The live run showed `status` reading cells=144 after one `objects near` with nobody in space:
            // the verdict 'is this told' runs the real query, which inserted the cells it walked. The
            // earlier test missed it because a real observe had already cached the same cells.
            assertEquals(0, service.contentStats().orElseThrow().cachedCells(), "the fixture starts empty");

            service.objectsNear(IN_THE_CRADLE, 4_000, 5_000, 1L, Optional.empty(), Optional.empty());
            service.inspect(FIRST, IN_THE_CRADLE, 1L);

            SpaceSkyService.ContentStats after = service.contentStats().orElseThrow();
            assertEquals(0, after.cachedCells(), "a diagnostic must not fill the cache");
            assertEquals(0L, after.cacheHits());
            assertEquals(0L, after.cacheMisses());
            assertEquals(0, after.lastCellsVisited());
        }

        @Test
        @DisplayName("inspecting a key with a number too large for an int explains it instead of throwing")
        void inspectHugeNumbers() {
            for (String path : List.of("cradle_rocks/g99999999999/1.2.0", "cradle_rocks/g1/99999999999.2.0",
                    "cradle_rocks/g1/1.-99999999999.0")) {
                List<String> lines = service.inspect(new CelestialKey("voidcraft", path), IN_THE_CRADLE, 1L);
                assertTrue(lines.stream().anyMatch(line -> line.contains("out of range")), path + " " + lines);
            }
            List<String> slot = service.inspect(new CelestialKey("voidcraft", "cradle_rocks/g1/1.2.99999999999"),
                    IN_THE_CRADLE, 1L);
            assertTrue(slot.stream().anyMatch(line -> line.contains("no such object")), slot.toString());
        }

        @Test
        @DisplayName("an object the cell budget cut says so, rather than blaming the per-observer cap")
        void budgetCutIsNamed() {
            // A review found that an object missing from the sky because the query ran out of cells was
            // reported as "cut by the per-observer cap of 64", sending an operator to the wrong limit.
            SpaceSkyService busy = SpaceSkyService.standard();
            busy.boot(Optional.empty(), at(0));
            busy.applyContent(crowdedBelt(), PIN, List.of(), List.of(), List.of(), at(0));

            WorldPoint centre = new WorldPoint(3_600_000, 150, 0);
            busy.observe(new ActorKey(5), centre, at(1), Optional.empty());
            List<String> cutNotes = busy.objectsNear(centre, 4_000, 5_000, 1L, Optional.empty(),
                    Optional.empty()).objects().stream()
                    .filter(object -> !object.projected()).map(SpaceSkyService.NearbyObject::note)
                    .filter(note -> note.startsWith("not told: cut by")).toList();

            assertFalse(cutNotes.isEmpty(), "the fixture should leave some objects untold");
            assertTrue(busy.contentStats().orElseThrow().cellCapHits() >= 1,
                    "a real sky query should have reached the cell cap");
            for (String note : cutNotes) {
                assertTrue(note.contains("cell budget"), note);
            }
        }

        @Test
        @DisplayName("the list is cut at the limit, keeping the nearest")
        void limit() {
            List<SpaceSkyService.NearbyObject> all = service.objectsNear(IN_THE_CRADLE, 4_000, 5_000, 1L,
                    Optional.empty(), Optional.empty()).objects();
            List<SpaceSkyService.NearbyObject> five = service.objectsNear(IN_THE_CRADLE, 4_000, 5, 1L,
                    Optional.empty(), Optional.empty()).objects();
            assertEquals(5, five.size());
            assertEquals(all.subList(0, 5), five);
        }

        @Test
        @DisplayName("an unimplemented generation lists only the curated objects")
        void unsupportedGeneration() {
            SpaceSkyService blind = SpaceSkyService.standard();
            blind.boot(Optional.empty(), at(0));
            blind.applyContent(fullPack(), new SpaceSkyService.ObjectsPin(42L, 99, true), List.of(), List.of(),
                    List.of(), at(0));
            assertEquals(List.of(FIRST),
                    blind.objectsNear(IN_THE_CRADLE, 4_000, 5_000, 1L, Optional.empty(),
                            Optional.empty()).objects().stream()
                            .map(SpaceSkyService.NearbyObject::key).toList());
        }

        @Test
        @DisplayName("inspecting a curated object, a procedural one, a region and a type each says what it is")
        void inspect() {
            List<String> curated = service.inspect(FIRST, IN_THE_CRADLE, 1L);
            assertTrue(curated.stream().anyMatch(line -> line.contains("curated")), curated.toString());
            assertTrue(curated.stream().anyMatch(line -> line.contains("150300")), curated.toString());

            CelestialKey procedural = service.objectsNear(IN_THE_CRADLE, 1_000, 500, 1L, Optional.empty(),
                    Optional.empty()).objects().stream()
                    .map(SpaceSkyService.NearbyObject::key).filter(key -> !key.equals(FIRST)).findFirst().orElseThrow();
            List<String> lines = service.inspect(procedural, IN_THE_CRADLE, 1L);
            assertTrue(lines.stream().anyMatch(line -> line.contains("generation 1")), lines.toString());
            assertTrue(lines.stream().anyMatch(line -> line.contains("seed")), lines.toString());

            assertTrue(service.inspect(CRADLE, IN_THE_CRADLE, 1L).stream()
                    .anyMatch(line -> line.contains("region") && line.contains("3000")));
            assertTrue(service.inspect(ROCK, IN_THE_CRADLE, 1L).stream().anyMatch(line -> line.contains("type")));
        }

        @Test
        @DisplayName("a key from another generation, a malformed key and an unknown one are each explained")
        void inspectRefusals() {
            List<String> otherGeneration = service.inspect(
                    new CelestialKey("voidcraft", "cradle_rocks/g2/1.1.0"), IN_THE_CRADLE, 1L);
            assertTrue(otherGeneration.stream().anyMatch(line -> line.contains("generation 2")
                    && line.contains("pinned to 1")), otherGeneration.toString());
            List<String> malformed = service.inspect(new CelestialKey("voidcraft", "cradle_rocks/g1/banana"),
                    IN_THE_CRADLE, 1L);
            assertTrue(malformed.stream().anyMatch(line -> line.contains("no such")), malformed.toString());
            List<String> unknown = service.inspect(new CelestialKey("voidcraft", "nothing"), IN_THE_CRADLE, 1L);
            assertTrue(unknown.stream().anyMatch(line -> line.contains("no such")), unknown.toString());
        }

        @Test
        @DisplayName("a procedural key that the planner would not place is reported as absent, not invented")
        void absentSlot() {
            // Cell (10000, 10000) is far outside the Cradle region, so no object can exist there.
            List<String> lines = service.inspect(
                    new CelestialKey("voidcraft", "cradle_rocks/g1/10000.10000.0"), IN_THE_CRADLE, 1L);
            assertTrue(lines.stream().anyMatch(line -> line.contains("no such")), lines.toString());
        }

        @Test
        @DisplayName("an object's LOD is what the standard policy gives its apparent size")
        void lodMatchesThePolicy() {
            for (SpaceSkyService.NearbyObject object : service.objectsNear(IN_THE_CRADLE, 2_000, 500, 1L,
                    Optional.empty(), Optional.empty()).objects()) {
                Optional<SpaceLod> expected = dev.voidcraft.model.celestial.LodPolicy.standard()
                        .lodFor(object.angularRadiusRadians());
                assertEquals(expected, object.lod());
            }
        }
    }

    @Nested
    @DisplayName("bands")
    class Bands {

        @BeforeEach
        void boot() {
            service.boot(Optional.empty(), at(0));
        }

        @Test
        @DisplayName("a world pinned to generation 1 admits against 384 m: a rock at y 500 is refused, with a reason")
        void g1Refuses() {
            SpaceSkyService.ContentReport report =
                    service.applyContent(packWithCuratedAt(500),
                            new SpaceSkyService.ObjectsPin(42L, 1, true), List.of(), List.of(), List.of(), at(0));
            assertEquals(SlabBand.G1, service.catalog().orElseThrow().band());
            assertTrue(report.refusals().stream().anyMatch(r -> r.code() == SpaceFaultCode.NOT_IN_SLAB
                    && r.detail().contains("generation 1")));
        }

        @Test
        @DisplayName("a world pinned to generation 2 admits the same rock")
        void g2Admits() {
            SpaceSkyService.ContentReport report =
                    service.applyContent(packWithCuratedAt(500),
                            new SpaceSkyService.ObjectsPin(42L, 2, true), List.of(), List.of(), List.of(), at(0));
            assertEquals(SlabBand.G2, service.catalog().orElseThrow().band());
            assertTrue(report.proceduralEnabled());
            assertTrue(report.refusals().stream().noneMatch(r -> r.code() == SpaceFaultCode.NOT_IN_SLAB));
        }

        @Test
        @DisplayName("a generation this build lacks turns procedural placement off and uses the narrowest band")
        void unknownGenerationUsesTheNarrowestBand() {
            SpaceSkyService.ContentReport report =
                    service.applyContent(packWithCuratedAt(500),
                            new SpaceSkyService.ObjectsPin(42L, 99, true), List.of(), List.of(), List.of(), at(0));
            assertFalse(report.proceduralEnabled());
            assertEquals(SlabBand.narrowest(), service.catalog().orElseThrow().band());
            assertTrue(report.refusals().stream().anyMatch(r -> r.code() == SpaceFaultCode.NOT_IN_SLAB));
        }
    }
}
