package dev.voidcraft.domain.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.HullFaces;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #1055: the face survey that replaces the six-side mean of the first block's armour class. */
class HullFaceSurveyTest {

    private static final MaterialCatalog CATALOG = ProductionMaterialCatalog.create();
    private static final EnvironmentTuning TUNING = EnvironmentTuning.defaults();
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId STRATEGIC = new BlockTypeId("voidcraft", "strategic_armor");

    /** A hollow box one cell thick: plating with air inside. */
    private static Function<BlockCell, Optional<BlockTypeId>> shell(BlockRegion box, BlockTypeId skin) {
        return cell -> {
            boolean inside = box.contains(cell);
            boolean wall = cell.x() == box.min().x() || cell.x() == box.max().x()
                    || cell.y() == box.min().y() || cell.y() == box.max().y()
                    || cell.z() == box.min().z() || cell.z() == box.max().z();
            return inside && wall ? Optional.of(skin) : Optional.empty();
        };
    }

    private static int onePlateStop() {
        return dev.voidcraft.model.environment.EnvironmentStrikes.layerStopPermille(CATALOG.profileOf(PLATE), TUNING);
    }

    private static HullFaces survey(BlockRegion box, Function<BlockCell, Optional<BlockTypeId>> cells, int budget) {
        HullFaceSurvey job = new HullFaceSurvey(box, CATALOG, TUNING, 1L);
        int calls = 0;
        while (!job.advance(cells, budget)) {
            calls++;
            assertTrue(calls < 100_000, "the survey finishes");
        }
        assertTrue(job.reads() <= HullFaceSurvey.maxReads());
        return job.result();
    }

    @Test
    @DisplayName("every face of a closed hull is hull, its area is its area, and one plate stops what one plate stops")
    void closedHull() {
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(9, 5, 19));
        HullFaces faces = survey(box, shell(box, PLATE), 4_096);
        assertEquals(6, faces.faces().size());
        HullFaces.Face port = faces.faces().get(ShieldRegion.PORT);
        assertEquals(6 * 20, port.faceCells());
        assertEquals(port.faceCells(), port.exposedCells(), 1e-9);
        assertTrue(port.patches().stream().allMatch(patch -> patch.cell().x() == 9), "PORT is +X: " + port);
        assertTrue(port.patches().stream().allMatch(patch -> patch.armorClass() == 12));
        // A ray through the middle of the face crosses one plate; one grazing along a deck or a wall crosses more.
        long onePlate = port.patches().stream().filter(p -> p.stopPermille() > 350 && p.stopPermille() < 450).count();
        assertTrue(onePlate * 2 >= port.patches().size(), "most rays cross one hull plate: " + port);
        assertTrue(port.patches().stream().allMatch(p -> p.stopPermille() >= onePlateStop()), port.toString());
        assertTrue(faces.faces().get(ShieldRegion.STARBOARD).patches().stream()
                .allMatch(patch -> patch.cell().x() == 0), "STARBOARD is -X");
    }

    @Test
    @DisplayName("a sparse face shows less hull than its box, and heavier armour stops more")
    void sparseAndArmoured() {
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(11, 11, 11));
        // Only the lower half of the hull exists: a ship whose box is taller than she is.
        Function<BlockCell, Optional<BlockTypeId>> half = cell -> cell.y() < 6 ? shell(box, STRATEGIC).apply(cell)
                : Optional.empty();
        HullFaces faces = survey(box, half, 4_096);
        HullFaces.Face forward = faces.faces().get(ShieldRegion.FORWARD);
        assertEquals(forward.faceCells() / 2.0, forward.exposedCells(), forward.faceCells() * 0.2);
        assertTrue(forward.meanStopPermille().orElseThrow() > 990, "strategic armour");
    }

    @Test
    @DisplayName("an unreadable cell drops its ray; a tight budget still finishes; a larger face gets more rays")
    void boundedAndHonest() {
        BlockRegion box = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(9, 9, 9));
        Function<BlockCell, Optional<BlockTypeId>> unreadable = cell -> Optional.of(HullFaceSurvey.UNREAD);
        HullFaces none = survey(box, unreadable, 64);
        assertTrue(none.faces().values().stream().allMatch(face -> face.patches().isEmpty()));
        HullFaces tight = survey(box, shell(box, PLATE), 33);
        assertEquals(survey(box, shell(box, PLATE), 100_000), tight, "a budget changes when, not what");
        assertEquals(HullFaceSurvey.MIN_GRID, HullFaceSurvey.grid(4));
        assertEquals(HullFaceSurvey.MAX_GRID, HullFaceSurvey.grid(1_000_000));
        assertTrue(HullFaceSurvey.grid(40 * 250) > HullFaceSurvey.grid(10 * 20));
        assertFalse(new HullFaceSurvey(box, CATALOG, TUNING, 1L).finished());
    }
}
