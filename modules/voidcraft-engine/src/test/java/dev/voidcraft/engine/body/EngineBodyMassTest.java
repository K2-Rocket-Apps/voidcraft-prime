package dev.voidcraft.engine.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** A body that lost blocks weighs what a new body of the blocks that are left would weigh, to the last bit. */
class EngineBodyMassTest {

    private static final MaterialTable TABLE = LabTables.named("A");

    @Test
    void weightCentreAndInertiaFollowTheBlocksThatAreLeft() {
        Random random = new Random(1049);
        BodyCells.Builder all = BodyCells.builder();
        List<int[]> cells = new ArrayList<>();
        for (int cell = 0; cell < 3000; cell++) {
            int[] at = {random.nextInt(60) - 30, random.nextInt(20) - 40, random.nextInt(90), 1 + random.nextInt(200)};
            if (cells.stream().noneMatch(c -> c[0] == at[0] && c[1] == at[1] && c[2] == at[2])) {
                cells.add(at);
                all.put(at[0], at[1], at[2], at[3]);
            }
        }
        EngineBody body = body(all.build());
        BodyCells.Builder rest = BodyCells.builder();
        for (int[] at : cells) {
            if (random.nextInt(3) == 0) {
                body.remove(new BlockCell(at[0], at[1], at[2]));
            } else {
                rest.put(at[0], at[1], at[2], at[3]);
            }
        }
        body.place(new BlockCell(200, 0, 0), 7);
        rest.put(200, 0, 0, 7);
        assertEquals(body(rest.build()).mass(), body.mass());
    }

    private static EngineBody body(BodyCells cells) {
        return new EngineBody(BodyStart.hull(new BodyId(1), cells, BodyMotion.still(WorldPoint.ORIGIN,
                Rotation.IDENTITY)), TABLE);
    }
}
