package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.launcher.LauncherMagazineAssociationSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Every torpedo tube she carries has its own two magazines, placed so the nearest-launcher rule cannot
 * mistake them: the production discovery rules author her launchers and magazines from her blocks, and
 * every magazine is capital, like every tube, and strictly nearer one tube than any other — the
 * distance {@link LauncherMagazineAssociationSystem} assigns by, with no tie for its cell-order
 * tie-break to decide — and each tube is the nearest for exactly two.
 *
 * <p>The assignment itself is the production system's, and it runs on a registry of physically
 * discovered components; that is proved in-process at her full size by {@code
 * SandboxCoscoIntegrationTest}, where every magazine discovery authors from her blocks is fed by the
 * tube this test expects.
 */
class CoscoMagazineAssociationTest {

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyTubeHasItsOwnTwoMagazinesUnambiguously(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoRaster raster = CoscoRaster.of(profile);
        List<DiscoveredComponent> launchers = new ArrayList<>();
        List<DiscoveredComponent> magazines = new ArrayList<>();
        for (CoscoComponents.Found f : CoscoComponents.discover(raster)) {
            if (f.component().typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
                launchers.add(f.component());
            } else if (f.component().typeId().equals(LauncherTypes.MAGAZINE)) {
                magazines.add(f.component());
            }
        }
        assertEquals(expect.tubes(), launchers.size(),
                "her torpedo tubes: four ahead, two astern, two a side, two above, two below");
        assertEquals(2 * expect.tubes(), magazines.size(), "two magazines a tube");
        Map<BlockCell, Integer> fed = new HashMap<>();
        for (DiscoveredComponent magazine : magazines) {
            assertEquals(ComponentGrade.CAPITAL, magazine.grade(), "a capital magazine at " + cell(magazine));
            DiscoveredComponent nearest = null;
            long best = Long.MAX_VALUE;
            long second = Long.MAX_VALUE;
            for (DiscoveredComponent launcher : launchers) {
                long d = distanceSquared(cell(magazine), cell(launcher));
                if (d < best) {
                    second = best;
                    best = d;
                    nearest = launcher;
                } else if (d < second) {
                    second = d;
                }
            }
            assertTrue(best < second, "the magazine at " + cell(magazine) + " is strictly nearer one tube ("
                    + best + ") than any other (" + second + ")");
            fed.merge(cell(nearest), 1, Integer::sum);
        }
        for (DiscoveredComponent launcher : launchers) {
            assertEquals(ComponentGrade.CAPITAL, launcher.grade(), "a capital tube at " + cell(launcher));
            assertEquals(2, fed.getOrDefault(cell(launcher), 0), "the tube at " + cell(launcher) + " is fed by two");
        }
    }

    private static BlockCell cell(DiscoveredComponent component) {
        return component.placement().cell();
    }

    private static long distanceSquared(BlockCell a, BlockCell b) {
        long dx = a.x() - b.x();
        long dy = a.y() - b.y();
        long dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
