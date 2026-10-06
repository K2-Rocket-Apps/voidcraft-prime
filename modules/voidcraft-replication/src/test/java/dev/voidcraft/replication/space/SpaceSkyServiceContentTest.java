package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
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
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceTransition;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0108 D3 and D8 at the service: a content pack applied over a saved registry without losing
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
    private static final SpaceSkyService.ObjectsPin PIN = new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1);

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
        return new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000);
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

    private static ContentContents fullPack() {
        return pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()), List.of(firstRock()));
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
        @DisplayName("a saved world with Sol, Earth, a saved-only body and a transition boots, and the pack adds to it")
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
            List<SpaceTransition> transitionsAfterBoot = service.contents().transitions();
            long revisionBefore = service.registryRevision();

            SpaceSkyService.ContentReport report = service.applyContent(fullPack(), PIN, at(100));

            assertTrue(report.applied());
            assertEquals(List.of(), report.refusals());
            SpaceContents after = service.contents();
            assertEquals(List.of(SolSeed.SYSTEM), after.systems(), "Sol must be registered exactly once");
            assertEquals(List.of(SOL, SolSeed.EARTH.key(), MARS, LEGACY),
                    after.bodies().stream().map(CelestialBody::key).toList(),
                    "the pack's bodies, then the saved-only one, each exactly once");
            assertTrue(after.bodies().contains(legacy()), "the saved-only body must survive the upgrade");
            assertEquals(transitionsAfterBoot, after.transitions());
            assertTrue(service.registryRevision() > revisionBefore);
        }

        @Test
        @DisplayName("a body the pack declares replaces the saved one with the same key")
        void packWins() {
            CelestialBody bigger = CelestialBody.orbiting(SolSeed.EARTH.key(), CelestialKind.PLANET, SOL,
                    OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 7_000_000L);
            service.boot(Optional.of(new SpaceContents(List.of(SolSeed.SYSTEM),
                    List.of(SolSeed.SUN, SolSeed.EARTH), List.of())), at(0));
            service.applyContent(pack(List.of(SolSeed.SUN, bigger), List.of()), PIN, at(0));
            assertTrue(service.contents().bodies().contains(bigger));
            assertFalse(service.contents().bodies().contains(SolSeed.EARTH));
        }

        @Test
        @DisplayName("a fresh world is seeded with Sol and then has the pack applied once, not twice")
        void freshWorld() {
            service.boot(Optional.empty(), at(0));
            service.applyContent(fullPack(), PIN, at(0));
            assertEquals(List.of(SolSeed.SYSTEM), service.contents().systems());
            assertEquals(List.of(SOL, SolSeed.EARTH.key(), MARS),
                    service.contents().bodies().stream().map(CelestialBody::key).toList());
        }

        @Test
        @DisplayName("content cannot be applied before boot, or twice")
        void orderIsEnforced() {
            assertThrows(IllegalStateException.class, () -> service.applyContent(fullPack(), PIN, at(0)));
            service.boot(Optional.empty(), at(0));
            service.applyContent(fullPack(), PIN, at(0));
            assertThrows(IllegalStateException.class, () -> service.applyContent(fullPack(), PIN, at(1)));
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
            SpaceSkyService.ContentReport report = service.applyContent(fullPack(), PIN, at(0));
            assertTrue(report.proceduralEnabled());
            assertEquals(ObjectGeneration.G1, report.generation());
            assertTrue(report.addressableObjects() > 0);
            assertNotEquals(0L, report.fingerprint());
        }

        @Test
        @DisplayName("an unimplemented generation disables procedural content, keeps curated, and says so")
        void unsupported() {
            SpaceSkyService.ContentReport report =
                    service.applyContent(fullPack(), new SpaceSkyService.ObjectsPin(42L, 99), at(0));
            assertTrue(report.applied());
            assertFalse(report.proceduralEnabled());
            assertEquals(99, report.generation());
            assertTrue(report.refusals().stream()
                    .anyMatch(refusal -> refusal.code() == SpaceFaultCode.GENERATION_UNSUPPORTED));

            SkyProjection sky = service.observe(WATCHER, IN_THE_CRADLE, at(1)).orElseThrow();
            List<CelestialProjection> asteroids = sky.bodies().stream()
                    .filter(body -> body.kind() == CelestialKind.ASTEROID).toList();
            assertEquals(List.of(FIRST), asteroids.stream().map(CelestialProjection::key).toList(),
                    "only the curated rock appears when no generation can plan the rest");
        }

        @Test
        @DisplayName("with generation 1 the same observer is told about many more rocks")
        void supportedTellsAboutMany() {
            service.applyContent(fullPack(), PIN, at(0));
            SkyProjection sky = service.observe(WATCHER, IN_THE_CRADLE, at(1)).orElseThrow();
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
            service.applyContent(fullPack(), PIN, at(0));
            SkyProjection sky = service.observe(WATCHER, new WorldPoint(100_000, 0, 0), at(1)).orElseThrow();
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
            service.applyContent(fullPack(), PIN, at(0));
        }

        @Test
        @DisplayName("reload before apply is refused")
        void beforeApply() {
            SpaceSkyService fresh = SpaceSkyService.standard();
            fresh.boot(Optional.empty(), at(0));
            assertThrows(IllegalStateException.class, () -> fresh.reloadContent(fullPack(), at(1)));
        }

        @Test
        @DisplayName("a valid reload bumps the content revision and resends to an observer who was up to date")
        void validReload() {
            SkyProjection first = service.observe(WATCHER, IN_THE_CRADLE, at(1)).orElseThrow();
            assertFalse(keys(first).contains(SECOND));
            assertEquals(Optional.empty(), service.observe(WATCHER, IN_THE_CRADLE, at(2)),
                    "nothing changed, so nothing is sent");
            long contentBefore = service.contentRevision();

            SpaceSkyService.ContentReport report = service.reloadContent(
                    pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()),
                            List.of(firstRock(), new CuratedObject(SECOND, ROCK, 150_100, 128, 100, 10))), at(3));

            assertTrue(report.applied());
            assertTrue(service.contentRevision() > contentBefore);
            SkyProjection resent = service.observe(WATCHER, IN_THE_CRADLE, at(4)).orElseThrow();
            assertTrue(keys(resent).contains(SECOND), "the reload must reach an already up-to-date observer");
        }

        @Test
        @DisplayName("a reload keeps the pin, so a rock keeps its key across it")
        void reloadKeepsThePin() {
            SkyProjection before = service.observe(WATCHER, IN_THE_CRADLE, at(1)).orElseThrow();
            service.reloadContent(fullPack(), at(2));
            service.leave(WATCHER, at(2));
            SkyProjection after = service.observe(WATCHER, IN_THE_CRADLE, at(1)).orElseThrow();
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

            SpaceSkyService.ContentReport report = service.reloadContent(hopeless, at(5));

            assertFalse(report.applied());
            assertTrue(report.refusals().stream().anyMatch(r -> r.code() == SpaceFaultCode.UNKNOWN_REGION));
            assertSame(catalogBefore, service.catalog().orElseThrow());
            assertEquals(contentBefore, service.contentRevision());
            assertEquals(registryBefore, service.registryRevision());
        }

        @Test
        @DisplayName("a partly refused reload applies the valid part and reports the rest")
        void partlyRefused() {
            ContentContents partly = pack(List.of(SolSeed.SUN, SolSeed.EARTH, mars()),
                    List.of(firstRock(),
                            new CuratedObject(SECOND, new CelestialKey("voidcraft", "ghost"), 0, 100, 0, 5)));
            SpaceSkyService.ContentReport report = service.reloadContent(partly, at(6));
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
            service.applyContent(fullPack(), PIN, at(0));
            service.observe(WATCHER, IN_THE_CRADLE, at(1));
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
    @DisplayName("looking around (the diagnostics' source of truth)")
    class Around {

        @BeforeEach
        void run() {
            service.boot(Optional.empty(), at(0));
            service.applyContent(fullPack(), PIN, at(0));
        }

        @Test
        @DisplayName("nothing is found before content is applied")
        void beforeContent() {
            SpaceSkyService bare = SpaceSkyService.standard();
            bare.boot(Optional.empty(), at(0));
            assertEquals(List.of(), bare.objectsNear(IN_THE_CRADLE, 500, 50, 1L));
            assertEquals(List.of("space content is not running"), bare.inspect(FIRST, IN_THE_CRADLE, 1L));
        }

        @Test
        @DisplayName("objects come nearest first, within the radius, each with its LOD and why it is or is not told")
        void nearestFirst() {
            List<SpaceSkyService.NearbyObject> near = service.objectsNear(IN_THE_CRADLE, 1_000, 500, 1L);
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
            Set<CelestialKey> inTheSky = service.observe(WATCHER, IN_THE_CRADLE, at(1)).orElseThrow().bodies().stream()
                    .filter(body -> body.kind() == CelestialKind.ASTEROID).map(CelestialProjection::key)
                    .collect(java.util.stream.Collectors.toSet());
            Set<CelestialKey> reportedTold = service.objectsNear(IN_THE_CRADLE, 4_000, 5_000, 1L).stream()
                    .filter(SpaceSkyService.NearbyObject::projected).map(SpaceSkyService.NearbyObject::key)
                    .collect(java.util.stream.Collectors.toSet());
            assertFalse(inTheSky.isEmpty());
            assertEquals(inTheSky, reportedTold);
        }

        @Test
        @DisplayName("an object past its type's range is reported as not told, with the range as the reason")
        void beyondRange() {
            SpaceSkyService.NearbyObject far = service
                    .objectsNear(new WorldPoint(146_000, 128.5, 0.5), 8_000, 5_000, 1L).stream()
                    .filter(object -> object.key().equals(FIRST)).findFirst().orElseThrow();
            assertFalse(far.projected());
            assertTrue(far.note().contains("4000"), far.note());
        }

        @Test
        @DisplayName("the list is cut at the limit, keeping the nearest")
        void limit() {
            List<SpaceSkyService.NearbyObject> all = service.objectsNear(IN_THE_CRADLE, 4_000, 5_000, 1L);
            List<SpaceSkyService.NearbyObject> five = service.objectsNear(IN_THE_CRADLE, 4_000, 5, 1L);
            assertEquals(5, five.size());
            assertEquals(all.subList(0, 5), five);
        }

        @Test
        @DisplayName("an unimplemented generation lists only the curated objects")
        void unsupportedGeneration() {
            SpaceSkyService blind = SpaceSkyService.standard();
            blind.boot(Optional.empty(), at(0));
            blind.applyContent(fullPack(), new SpaceSkyService.ObjectsPin(42L, 99), at(0));
            assertEquals(List.of(FIRST),
                    blind.objectsNear(IN_THE_CRADLE, 4_000, 5_000, 1L).stream()
                            .map(SpaceSkyService.NearbyObject::key).toList());
        }

        @Test
        @DisplayName("inspecting a curated object, a procedural one, a region and a type each says what it is")
        void inspect() {
            List<String> curated = service.inspect(FIRST, IN_THE_CRADLE, 1L);
            assertTrue(curated.stream().anyMatch(line -> line.contains("curated")), curated.toString());
            assertTrue(curated.stream().anyMatch(line -> line.contains("150300")), curated.toString());

            CelestialKey procedural = service.objectsNear(IN_THE_CRADLE, 1_000, 500, 1L).stream()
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
            for (SpaceSkyService.NearbyObject object : service.objectsNear(IN_THE_CRADLE, 2_000, 500, 1L)) {
                Optional<SpaceLod> expected = dev.voidcraft.model.celestial.LodPolicy.standard()
                        .lodFor(object.angularRadiusRadians());
                assertEquals(expected, object.lod());
            }
        }
    }
}
