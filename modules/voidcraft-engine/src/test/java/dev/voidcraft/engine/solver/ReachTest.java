package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.force.DragTable;
import dev.voidcraft.engine.force.OutsideLoad;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReachTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);

    private static Mover cube(int id, double z, double speed, double change) {
        LabHull hull = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1);
        BodyMotion at = new BodyMotion(new WorldPoint(0, 0, z), Rotation.IDENTITY,
                new WorldVector(0, 0, speed), WorldVector.ZERO);
        EngineBody body = new EngineBody(BodyStart.hull(new BodyId(id), hull.with(TABLE), at), TABLE);
        WorldVector force = new WorldVector(0, 0, change * body.mass().kilograms() / RegionConfig.STEP);
        OutsideLoad load = new OutsideLoad(force, WorldVector.ZERO, DragTable.NONE);
        return new Mover(body, id - 1, new Outside(List.of(),
                List.of(new Outside.Load("braking", load, true, false))), false);
    }

    @Test
    void aCommonCruiseSpeedCannotHideABrakingShip() {
        double still = Reach.travel(cube(1, 0, 0, 0), cube(2, 1.25, 0, -300), RegionConfig.STEP, true);
        double moving = Reach.travel(cube(1, 0, 200, 0), cube(2, 1.25, 200, -300), RegionConfig.STEP, true);
        assertTrue(still >= 2.5);
        assertEquals(still, moving, 1e-9);
    }

    @Test
    void aShipCanComeBackToHerStartingPointAfterCrossingAnother() {
        // Halfway through this stroke she is 1.25 m ahead, clear of her own starting cell.
        double reach = Reach.travel(cube(1, 0, 300, -600), cube(2, 2, 0, 0), RegionConfig.STEP, true);
        assertTrue(reach >= 1.25);
    }
}
