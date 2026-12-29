package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ShipPowerHardwareTest {
    @Test
    void allFiveEndeavourBreakersIsolateTheirBatteryBank() {
        for (Blueprint hull : List.of(EndeavourHull.blueprint(), EndeavourTwoHull.blueprint(),
                EndeavourThreeHull.blueprint(), EndeavourFourHull.blueprint(), EndeavourFiveHull.blueprint())) {
            var cells = nodes(hull);
            var core = EndeavourHull.WARP_CORE.get(0);
            assertTrue(reachable(cells, core, null).containsAll(EndeavourHull.STORAGE));
            assertFalse(reachable(cells, core, EndeavourHull.BREAKER).contains(EndeavourHull.STORAGE.get(0)),
                    "an open breaker must disconnect the battery bank from the plant");
        }
    }

    @Test
    void eachBastionBreakerSeparatesWorkingHardwareFromHerPlant() {
        var hull = BastionHull.build().ship;
        var nodes = nodes(hull);
        BlockCell source = nodes.entrySet().stream().filter(e -> e.getValue() == PowerNodeRole.GENERATOR)
                .findFirst().orElseThrow().getKey();
        Set<BlockCell> fed = reachable(nodes, source, null);
        for (BlockCell breaker : BastionHull.BREAKERS) {
            Set<BlockCell> open = reachable(nodes, source, breaker);
            assertTrue(fed.stream().filter(c -> nodes.get(c) == PowerNodeRole.STORAGE).anyMatch(c -> !open.contains(c)),
                    "opening " + breaker + " must separate storage from the plant");
        }
    }

    @Test
    void thessalyAndConcordanceDorsalMountsActuallyCoverTheDorsalFace() {
        checkDorsal(ThessalyHull.build(), 2);
        checkDorsal(ConcordanceHull.build(), 5);
    }

    private static void checkDorsal(ShipworksBuild build, int expected) {
        var geometry = ShieldFieldGeometry.fittedTo(build.ship.asSource().bounds(), ShieldFieldGeometry.standard());
        var dorsal = build.fitted.entrySet().stream().filter(e -> e.getValue().contains("emitter (dorsal)"))
                .map(Map.Entry::getKey).toList();
        assertEquals(expected, dorsal.size());
        for (BlockCell cell : dorsal) {
            ModelPoint point = new ModelPoint(cell.x() + .5, cell.y() + .5, cell.z() + .5);
            assertEquals(ShieldRegion.DORSAL, ShieldClassifier.classifyLocalPoint(geometry, point).orElseThrow(),
                    cell.toString());
        }
    }

    static Map<BlockCell, PowerNodeRole> nodes(Blueprint hull) {
        var nodes = new java.util.HashMap<BlockCell, PowerNodeRole>();
        var catalog = OriginalHulls.catalog();
        hull.blocks().forEach((cell, block) -> catalog.find(block.type())
                .flatMap(entry -> entry.rule().discover(new BlockSample(cell, block.type(), true, block.facing())))
                .flatMap(component -> PowerTypes.roleOf(component.typeId()))
                .ifPresent(role -> nodes.put(cell, role)));
        return nodes;
    }

    static Set<BlockCell> reachable(Map<BlockCell, PowerNodeRole> nodes, BlockCell source, BlockCell openBreaker) {
        Set<BlockCell> visited = new HashSet<>();
        var pending = new ArrayDeque<BlockCell>();
        pending.add(source);
        visited.add(source);
        while (!pending.isEmpty()) {
            for (BlockCell next : neighbours(pending.removeFirst())) {
                if (nodes.containsKey(next) && !next.equals(openBreaker) && visited.add(next)) {
                    pending.addLast(next);
                }
            }
        }
        return visited;
    }

    private static List<BlockCell> neighbours(BlockCell cell) {
        return List.of(cell.offset(1, 0, 0), cell.offset(-1, 0, 0), cell.offset(0, 1, 0), cell.offset(0, -1, 0),
                cell.offset(0, 0, 1), cell.offset(0, 0, -1));
    }
}
