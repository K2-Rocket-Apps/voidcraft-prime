package dev.voidcraft.bootstrap.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.space.SpaceContentFiles;
import dev.voidcraft.domain.navigation.NavigationCatalog;
import dev.voidcraft.domain.navigation.NavigationCharts;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSpace;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.navigation.NavigationSaveCodec;
import dev.voidcraft.replication.space.SpaceContents;
import dev.voidcraft.replication.space.SpaceSkyService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0194: a world saved before Andromeda loads under the new data. Its space.dat registry, which holds four systems,
 * gains Ilith and Veyra when the default pack is applied at boot; its navigation.dat (schema 1, unchanged) restores
 * every chart and keeps its confirmed route current under the new charts, and Andromeda is uncharted to every ship.
 */
class SecondGalaxyOldSaveTest {

    private static final ShipKey SHIP = new ShipKey(21);
    private static final Set<String> NEW = Set.of("andromeda", "andromeda/threshold", "ilith", "ilith/aster",
            "ilith/morrow", "veyra", "veyra/sable", "lane/vael-ilith", "lane/ilith-veyra");

    private static boolean isNew(CelestialKey key) {
        return NEW.contains(key.path());
    }

    private static boolean newSystem(CelestialKey key) {
        return key.path().equals("ilith") || key.path().startsWith("ilith/") || key.path().equals("veyra")
                || key.path().startsWith("veyra/");
    }

    /** The default pack as it was before this change: without Ilith, Veyra and their bodies. */
    private static ContentContents oldPack() {
        ContentContents pack = SpaceContentFiles.defaultPack();
        return new ContentContents(pack.systems().stream().filter(s -> !newSystem(s.key())).toList(),
                pack.bodies().stream().filter(b -> !newSystem(b.key())).toList(), pack.appearances(), pack.types(),
                pack.regions(), pack.distributions(), pack.curated(), pack.tuning(), pack.limits(), pack.vessels(),
                pack.templates(), pack.looks());
    }

    @Test
    @DisplayName("an old space.dat gains Ilith and Veyra when the pack is applied at boot, with nothing refused")
    void oldRegistry() {
        ContentContents old = oldPack();
        assertEquals(4, old.systems().size());
        SpaceSkyService service = SpaceSkyService.standard();
        service.boot(Optional.of(new SpaceContents(old.systems(), old.bodies(), List.of())), new TickStamp(100));
        SpaceSkyService.ContentReport report = service.applyContent(SpaceContentFiles.defaultPack(),
                new SpaceSkyService.ObjectsPin(42L, ObjectGeneration.G1, true), List.of(), List.of(), List.of(),
                new TickStamp(100));
        assertTrue(report.applied());
        assertEquals(List.of(), report.refusals());
        List<String> systems = service.contents().systems().stream().map(SystemDescriptor::key)
                .map(CelestialKey::path).toList();
        assertTrue(systems.containsAll(List.of("ilith", "veyra")), systems.toString());
        assertEquals(6, systems.size(), "every system once");
        List<String> bodies = service.contents().bodies().stream().map(CelestialBody::key).map(CelestialKey::path)
                .toList();
        assertTrue(bodies.containsAll(List.of("ilith", "ilith/aster", "ilith/morrow", "veyra", "veyra/sable")));
        assertEquals(bodies.size(), Set.copyOf(bodies).size(), "no body twice");
    }

    @Test
    @DisplayName("an old navigation.dat restores its charts and keeps its route current; Andromeda is uncharted")
    void oldNavigation() throws Exception {
        NavigationCharts now = DefaultChartsTest.jarCharts();
        NavigationCharts before = new NavigationCharts(
                now.destinations().stream().filter(d -> !isNew(d.key()) && !d.key().path().startsWith("andromeda"))
                        .toList(),
                now.lanes().stream().filter(l -> !isNew(l.key())).toList(), now.defaultRegion(),
                now.surveyRangeMetres(), now.refusals());
        ContentContents oldPack = oldPack();
        CelestialRegistry oldRegistry = new CelestialRegistry(RegistryLimits.standard());
        assertTrue(oldRegistry.load(oldPack.systems(), oldPack.bodies()).isClean());

        Map<ShipKey, RouteOrigin> where = new HashMap<>();
        NavigationSpace oldSpace = NavigationSpace.of(oldRegistry, SectorLayout.standard());
        NavigationService old = new NavigationService(oldSpace, RouteCostModel.standard(),
                (ship, tick) -> Optional.ofNullable(where.get(ship)), () -> 0L);
        NavigationCatalog oldCatalog = old.rebuild(before, oldRegistry);
        assertEquals(List.of(), oldCatalog.refusals());
        CelestialKey vael = new CelestialKey("voidcraft", "vael");
        old.knowledge().raise(SHIP, vael, ChartLevel.CHARTED);
        WorldPoint root = oldSpace.worldPositionOf(vael, 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(oldCatalog, oldSpace,
                new WorldPoint(root.x() + 600, 64, root.z() + 40_000), 0L).orElseThrow());
        old.survey(SHIP);
        RoutePlan plan = old.plan(SHIP, new CelestialKey("voidcraft", "barnard"), RoutePreference.FASTEST).plan()
                .orElseThrow();
        assertTrue(old.plans().confirm(plan, 5, old.knowledge().revision(SHIP)));
        byte[] file = NavigationSaveCodec.encode(new NavigationSaveCodec.Saved(oldCatalog.revision(),
                oldCatalog.fingerprint(), old.knowledge().snapshot(), old.plans().snapshot()));

        // The new build boots as NavigationRuntime does: the save's revision first, the charts, then the save.
        NavigationSaveCodec.Saved saved = NavigationSaveCodec.decode(file);
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        assertTrue(registry.load(SpaceContentFiles.defaultPack().systems(), SpaceContentFiles.defaultPack().bodies())
                .isClean());
        NavigationService fresh = new NavigationService(NavigationSpace.of(registry, SectorLayout.standard()),
                RouteCostModel.standard(), (ship, tick) -> Optional.ofNullable(where.get(ship)), () -> 0L);
        fresh.seedRevision(saved.catalogRevision(), saved.catalogFingerprint());
        NavigationCatalog catalog = fresh.rebuild(now, registry);
        assertTrue(catalog.revision() > saved.catalogRevision(), "the charts changed, so the revision moves on");
        fresh.knowledge().restore(saved.charts());
        fresh.plans().restore(saved.plans());
        assertEquals(0, fresh.plans().revalidate(catalog, fresh.knowledge()), "her route stays current");
        assertEquals(PlanStatus.CURRENT, fresh.plans().snapshot().get(0).status());
        assertEquals(saved.charts().size(), fresh.knowledge().snapshot().size());
        for (String path : List.of("andromeda", "ilith", "veyra", "ilith/aster")) {
            assertEquals(ChartLevel.UNCHARTED, fresh.knowledge().levelOf(SHIP,
                    catalog.destination(new CelestialKey("voidcraft", path)).orElseThrow()), path);
        }
        assertEquals(ChartLevel.CHARTED, fresh.knowledge().levelOf(SHIP,
                catalog.lane(new CelestialKey("voidcraft", "lane/vael-ilith")).orElseThrow(), catalog),
                "a lane out of a system she surveyed is known to her (ADR-0169), new or not");
        fresh.survey(SHIP);
        assertEquals(ChartLevel.CHARTED, fresh.knowledge().levelOf(SHIP,
                catalog.destination(new CelestialKey("voidcraft", "ilith")).orElseThrow()),
                "its far end at her next survey");
        assertEquals(ChartLevel.UNCHARTED, fresh.knowledge().levelOf(SHIP,
                catalog.destination(new CelestialKey("voidcraft", "veyra")).orElseThrow()));
    }
}
