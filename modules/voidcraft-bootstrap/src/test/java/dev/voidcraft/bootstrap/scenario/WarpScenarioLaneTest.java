package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.navigation.NavigationRuntime;
import dev.voidcraft.bootstrap.space.SpaceContentFiles;
import dev.voidcraft.domain.navigation.NavigationCharts;
import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSpace;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Review, 2026-12-28: {@code scenario warp <n>} lays its formation out from {@link WarpScenario.Orders#lane} of
 * ({@link WarpScenario#ORIGIN}, {@link WarpScenario#DESTINATION}), and each ship then turns in place onto the heading
 * the runtime gives her leg. That the two are one heading was believed, not shown. Here: the route the scenario plans
 * from where it builds is one lane leg from exactly those two systems, on the shipped charts; and the runtime's heading
 * for any lane leg is {@code WarpRuntime.laneDirection} of its two ends, the very call the scenario's {@code lane}
 * makes.
 */
class WarpScenarioLaneTest {

    private static final String RUNTIME = "dev/voidcraft/bootstrap/warp/WarpRuntime";
    private static final String LANE_DIRECTION = "laneDirection(Ldev/voidcraft/model/celestial/CelestialKey;"
            + "Ldev/voidcraft/model/celestial/CelestialKey;)Ljava/util/Optional;";

    private static CelestialKey key(String text) {
        int colon = text.indexOf(':');
        return new CelestialKey(text.substring(0, colon), text.substring(colon + 1));
    }

    @Test
    void theScenariosRouteIsOneLaneFromItsOriginToItsDestination() throws IOException {
        ContentContents pack = SpaceContentFiles.defaultPack();
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        assertTrue(registry.load(pack.systems(), pack.bodies()).isClean());
        NavigationSpace space = NavigationSpace.of(registry, SectorLayout.standard());
        Map<ShipKey, RouteOrigin> where = new HashMap<>();
        NavigationService service = new NavigationService(space, RouteCostModel.standard(),
                (ship, tick) -> Optional.ofNullable(where.get(ship)), () -> 0L);
        NavigationCharts charts;
        try (InputStream in = WarpScenarioLaneTest.class.getResourceAsStream(NavigationRuntime.JAR_CHARTS)) {
            assertNotNull(in);
            charts = NavigationChartsParser.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), "jar");
        }
        service.rebuild(charts, registry);
        ShipKey ship = new ShipKey(1);
        // Where the scenario builds her; the arena may move her a few hundred metres, which is still Sol's space.
        for (int[] off : new int[][] {{0, 0}, {600, 600}, {-600, -600}}) {
            WorldPoint at = new WorldPoint(WarpScenario.CENTRE.x() + 0.5 + off[0], WarpScenario.CENTRE.y(),
                    WarpScenario.CENTRE.z() + 0.5 + off[1]);
            RouteOrigin origin = RouteOrigin.inSpace(service.catalog(), space, at, 0L).orElseThrow();
            assertTrue(origin instanceof RouteOrigin.InSpace, origin::toString);
            assertEquals(key(WarpScenario.ORIGIN), ((RouteOrigin.InSpace) origin).system(), "she is built in Sol");
            where.put(ship, origin);
            // The plan the scenario confirms: "nav plan <ship> confirm voidcraft:centauri fastest".
            RoutePlan plan = service.plan(ship, key(WarpScenario.DESTINATION), RoutePreference.FASTEST).plan()
                    .orElseThrow();
            List<RouteLeg> warps = plan.legs().stream().filter(leg -> leg.mode() == LegMode.WARP).toList();
            assertEquals(1, warps.size(), plan::toString);
            assertEquals(plan.legs(), warps, "the jump is the whole route");
            Lane lane = service.catalog().lane(warps.get(0).lane().orElseThrow()).orElseThrow();
            assertEquals(key(WarpScenario.DESTINATION), warps.get(0).to());
            // The runtime's leg runs from the lane's other end (WarpRuntime.routeFact): the scenario's ORIGIN.
            assertEquals(key(WarpScenario.ORIGIN), lane.otherEnd(warps.get(0).to()));
        }
        // And that heading is not along the world's own axes, so a formation built facing south is not already on it.
        WorldPoint sol = space.worldPositionOf(key(WarpScenario.ORIGIN), 0L).orElseThrow();
        WorldPoint centauri = space.worldPositionOf(key(WarpScenario.DESTINATION), 0L).orElseThrow();
        assertTrue(Math.hypot(centauri.x() - sol.x(), centauri.z() - sol.z()) > 1, "the lane has a level heading");
    }

    @Test
    void theRuntimesHeadingForALaneLegIsLaneDirectionOfItsEnds() throws IOException {
        ClassNode runtime = new ClassNode();
        try (InputStream in = WarpScenarioLaneTest.class.getClassLoader().getResourceAsStream(RUNTIME + ".class")) {
            assertNotNull(in, RUNTIME);
            new ClassReader(in).accept(runtime, 0);
        }
        // direction(ShipKey, WarpLeg) is what the swing, the engage turn, the lane points and the arrival heading all
        // read; for a leg between two systems it must be the same call the scenario's Orders.lane is answered by.
        MethodNode direction = runtime.methods.stream().filter(m -> m.name.equals("direction")).findFirst()
                .orElseThrow();
        boolean calls = false;
        for (AbstractInsnNode insn : direction.instructions) {
            if (insn instanceof MethodInsnNode call && call.owner.equals(RUNTIME)
                    && (call.name + call.desc).equals(LANE_DIRECTION)) {
                calls = true;
            }
        }
        assertTrue(calls, "WarpRuntime.direction works a lane's heading out by laneDirection");
    }
}
