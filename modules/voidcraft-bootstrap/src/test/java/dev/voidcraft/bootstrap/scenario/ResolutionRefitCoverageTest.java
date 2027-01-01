package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Every graded block of each Resolution is of her version's class, but for the cores and the trunk, which were
 * picked by hand; and the first Resolution uses the same class as the first Endeavour in every family both carry.
 */
class ResolutionRefitCoverageTest {

    /**
     * The supercapital trunk under each plant's cores, in the lower deck's floor and the main deck's, fitted to the
     * first three versions with their capital cores.
     */
    static Set<BlockCell> trunk() {
        Set<BlockCell> trunk = new HashSet<>();
        for (int z = -13; z <= -4; z++) {
            trunk.add(new BlockCell(0, 1, z));
            trunk.add(new BlockCell(0, 5, z));
        }
        return trunk;
    }

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void everyGradedBlockIsOfTheVersionsClass(ResolutionRefit refit) {
        var design = refit.design().blocks();
        var hull = refit.blueprint().blocks();
        List<String> wrong = new ArrayList<>();
        int checked = 0;
        for (var entry : hull.entrySet()) {
            BlockCell cell = entry.getKey();
            BlockTypeId type = entry.getValue().type();
            if (picked(refit, cell)) {
                continue;
            }
            var family = familyOf(type);
            if (family.isEmpty()) {
                continue;
            }
            checked++;
            BlockTypeId expected = expected(refit, design.get(cell).type());
            if (!type.equals(expected)) {
                wrong.add(cell + " " + type + " (expected " + expected + ")");
            }
        }
        System.out.printf("RESOLUTIONCOVERAGE %s graded=%d wrong=%d%n", refit, checked, wrong.size());
        assertTrue(checked > 100, "the check must see her equipment");
        assertTrue(wrong.isEmpty(), refit + ": " + wrong);
    }

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void theCoresAndTrunkAreAsPicked(ResolutionRefit refit) {
        var hull = refit.blueprint().blocks();
        BlockTypeId core = refit.grade.aboveCapital()
                ? GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, refit.grade) : EndeavourHull.CAPITAL_CORE;
        for (BlockCell cell : ResolutionHull.CORES) {
            assertEquals(core, hull.get(cell).type(), refit + " core " + cell);
        }
        BlockTypeId trunk = refit.grade.aboveCapital()
                ? GradedBlocks.variant(PowerTypes.CONDUIT_BLOCK, refit.grade) : PowerTypes.CONDUIT_SUPERCAPITAL_BLOCK;
        for (BlockCell cell : trunk()) {
            assertEquals(trunk, hull.get(cell).type(), refit + " trunk " + cell);
        }
    }

    @Test
    void theFirstResolutionMatchesTheFirstEndeavourFamilyByFamily() {
        Map<String, Set<ComponentGrade>> endeavour = classes(EndeavourHull.blueprint(),
                new HashSet<>(EndeavourHull.WARP_CORE));
        Map<String, Set<ComponentGrade>> resolution = classes(ResolutionRefit.ONE.blueprint(), pickedCells());
        List<String> differ = new ArrayList<>();
        List<String> onlyHers = new ArrayList<>();
        resolution.forEach((family, grades) -> {
            var theirs = endeavour.get(family);
            if (theirs == null) {
                onlyHers.add(family + " " + grades);
            } else if (!theirs.equals(grades)) {
                differ.add(family + ": Resolution " + grades + ", Endeavour " + theirs);
            }
        });
        System.out.printf("RESOLUTIONMATCH families=%d only on the Resolution: %s%n", resolution.size(), onlyHers);
        assertTrue(differ.isEmpty(), "family by family: " + differ);
        for (String family : onlyHers) {
            assertTrue(family.endsWith("[STANDARD]"), "a family the Endeavour lacks is standard: " + family);
        }
    }

    /** What a refit puts where the design has {@code designed}: the version's class, or light where E1 is. */
    static BlockTypeId expected(ResolutionRefit refit, BlockTypeId designed) {
        var family = familyOf(designed);
        if (family.isEmpty()) {
            return designed;
        }
        BlockTypeId standard = family.get().getKey();
        Set<ComponentGrade> grades = family.get().getValue();
        if (refit == ResolutionRefit.ONE && grades.contains(ComponentGrade.LIGHT)
                && EndeavourHull.blueprint().blocks().values().stream()
                        .anyMatch(p -> p.type().equals(GradedBlocks.variant(standard, ComponentGrade.LIGHT)))) {
            return GradedBlocks.variant(standard, ComponentGrade.LIGHT);
        }
        return grades.contains(refit.grade) ? GradedBlocks.variant(standard, refit.grade) : designed;
    }

    static Optional<Map.Entry<BlockTypeId, Set<ComponentGrade>>> familyOf(BlockTypeId type) {
        return EndeavourRefit.FAMILIES.entrySet().stream()
                .filter(f -> GradedBlocks.isVariantOf(type, f.getKey(), f.getValue())).findFirst();
    }

    private static boolean picked(ResolutionRefit refit, BlockCell cell) {
        return !refit.grade.aboveCapital() && (ResolutionHull.CORES.contains(cell) || trunk().contains(cell));
    }

    private static Set<BlockCell> pickedCells() {
        Set<BlockCell> cells = new HashSet<>(ResolutionHull.CORES);
        cells.addAll(trunk());
        return cells;
    }

    /** The classes each family is built in on a hull, leaving out the cells picked by hand. */
    private static Map<String, Set<ComponentGrade>> classes(Blueprint hull, Set<BlockCell> skip) {
        Map<String, Set<ComponentGrade>> classes = new TreeMap<>();
        hull.blocks().forEach((cell, placement) -> {
            if (skip.contains(cell)) {
                return;
            }
            familyOf(placement.type()).ifPresent(family -> {
                for (ComponentGrade grade : family.getValue()) {
                    if (GradedBlocks.variant(family.getKey(), grade).equals(placement.type())) {
                        classes.computeIfAbsent(family.getKey().path(), k -> EnumSet.noneOf(ComponentGrade.class))
                                .add(grade);
                    }
                }
            });
        });
        return classes;
    }
}
