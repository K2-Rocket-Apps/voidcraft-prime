package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.BastionHull;
import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.EndeavourThreeHull;
import dev.voidcraft.bootstrap.scenario.EndeavourTwoHull;
import dev.voidcraft.bootstrap.scenario.StrakeHull;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Issue #43, ADR-0171 D2: every warp ship carries her coils in the class the owner chose, and every coil touches a run
 * of power blocks that reaches a reactor, so the drive the warp runtime finds is one her power can feed.
 */
class WarpCoilFittingTest {

    /** Conduit in every trunk class (ADR-0174 D7: plain, supercapital, strategic) and breakers. */
    private static final Set<String> POWER_PATHS = Set.of("power_conduit", "power_conduit_supercapital",
            "power_conduit_strategic", "power_breaker");

    @Test
    void endeavourOneCarriesEightLightCoilsEachFedFromHerReactors() {
        check(EndeavourHull.blueprint(), EndeavourHull.WARP_COILS, "warp_coil_light");
    }

    @Test
    void endeavourTwoIsRefittedToCapitalCoils() {
        check(EndeavourTwoHull.blueprint(), EndeavourHull.WARP_COILS, "warp_coil_capital");
    }

    @Test
    void endeavourThreeIsRefittedToStandardCoils() {
        check(EndeavourThreeHull.blueprint(), EndeavourHull.WARP_COILS, "warp_coil");
    }

    @Test
    void theStrakeCarriesEightStandardCoilsInHerNacelleStrips() {
        check(StrakeHull.blueprint(), StrakeHull.WARP_COILS, "warp_coil");
    }

    @Test
    void theBastionCarriesEightCapitalCoils() {
        check(BastionHull.blueprint(), BastionHull.WARP_COILS, "warp_coil_capital");
    }

    private static void check(Blueprint ship, List<BlockCell> coils, String path) {
        assertEquals(8, coils.size());
        Map<BlockCell, Blueprint.Placement> blocks = ship.blocks();
        for (BlockCell coil : coils) {
            Blueprint.Placement placed = blocks.get(coil);
            assertTrue(placed != null && placed.type().path().equals(path), coil + " holds " + placed);
            assertTrue(reachesReactor(blocks, coil), "the coil at " + coil + " is not fed from a reactor");
        }
    }

    /** A breadth-first walk from the coil's faces through conduit and breakers to any reactor core. */
    private static boolean reachesReactor(Map<BlockCell, Blueprint.Placement> blocks, BlockCell coil) {
        ArrayDeque<BlockCell> open = new ArrayDeque<>();
        Set<BlockCell> seen = new HashSet<>();
        open.add(coil);
        seen.add(coil);
        while (!open.isEmpty()) {
            BlockCell cell = open.poll();
            for (BlockCell next : neighbours(cell)) {
                if (!seen.add(next)) {
                    continue;
                }
                Blueprint.Placement placed = blocks.get(next);
                if (placed == null) {
                    continue;
                }
                String path = placed.type().path();
                if (path.startsWith("reactor_core")) {
                    return true;
                }
                if (POWER_PATHS.contains(path)) {
                    open.add(next);
                }
            }
        }
        return false;
    }

    private static List<BlockCell> neighbours(BlockCell c) {
        return List.of(new BlockCell(c.x() + 1, c.y(), c.z()), new BlockCell(c.x() - 1, c.y(), c.z()),
                new BlockCell(c.x(), c.y() + 1, c.z()), new BlockCell(c.x(), c.y() - 1, c.z()),
                new BlockCell(c.x(), c.y(), c.z() + 1), new BlockCell(c.x(), c.y(), c.z() - 1));
    }
}
