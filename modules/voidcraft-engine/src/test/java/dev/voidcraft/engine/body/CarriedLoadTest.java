package dev.voidcraft.engine.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What a caller may change on a body between two steps: loads that are not cells, and the wear of a cell. */
class CarriedLoadTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final int PLATE = TABLE.number(LabTables.block("voidcraft:hull_plating"), Place.HULL);
    private static final BodyId SHIP = new BodyId(1);

    private static BodyStart ship(BodyCells cells, List<CarriedLoad> loads) {
        return new BodyStart(SHIP, BodyKind.HULL, cells, BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY),
                loads, List.of());
    }

    private static EngineRegion region(BodyCells cells, List<CarriedLoad> loads) {
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD, TABLE, GroundSource.space(), List.of());
        region.add(ship(cells, loads));
        return region;
    }

    /** A load with the weight and the shape of a box of plates weighs like that box of plates. */
    @Test
    void aLoadCountsLikeTheBlocksItIsMadeOf() {
        BodyCells hull = BodyCells.builder().box(0, 0, 0, 3, 1, 9, PLATE).build();
        BodyCells cargo = BodyCells.builder().box(1, 2, 3, 2, 4, 6, PLATE).build();
        BodyMass box = new EngineBody(ship(cargo, List.of()), TABLE).mass();
        BodyCells both = BodyCells.builder().box(0, 0, 0, 3, 1, 9, PLATE).box(1, 2, 3, 2, 4, 6, PLATE).build();
        BodyMass expected = new EngineBody(ship(both, List.of()), TABLE).mass();

        EngineRegion region = region(hull, List.of());
        region.loads(SHIP, List.of(new CarriedLoad("cargo", box.kilograms(), box.centre(), box.inertia())));
        BodyMass loaded = region.view().body(SHIP).mass();
        assertEquals(expected.kilograms(), loaded.kilograms(), 1e-6);
        assertEquals(expected.centre().x(), loaded.centre().x(), 1e-9);
        assertEquals(expected.centre().y(), loaded.centre().y(), 1e-9);
        assertEquals(expected.centre().z(), loaded.centre().z(), 1e-9);
        for (ModelVector spin : List.of(new ModelVector(1, 0, 0), new ModelVector(0, 1, 0), new ModelVector(0, 0, 1))) {
            ModelVector one = expected.inertia().times(spin);
            ModelVector other = loaded.inertia().times(spin);
            assertEquals(one.x(), other.x(), 1e-3);
            assertEquals(one.y(), other.y(), 1e-3);
            assertEquals(one.z(), other.z(), 1e-3);
        }
        assertEquals(loaded, region(hull, List.of(new CarriedLoad("cargo", box.kilograms(), box.centre(),
                box.inertia()))).view().body(SHIP).mass(), "a load she starts with counts the same");
        region.loads(SHIP, List.of());
        assertEquals(new EngineBody(ship(hull, List.of()), TABLE).mass(), region.view().body(SHIP).mass());
    }

    /** A load taken aboard has the speed of the ship, and her blocks do not jump. */
    @Test
    void aHeavierShipIsPushedLess() {
        BodyCells hull = BodyCells.builder().box(0, 0, 0, 0, 0, 9, PLATE).build();
        EngineRegion region = region(hull, List.of());
        region.loads(SHIP, List.of(new CarriedLoad("cargo", 10_000, new ModelPoint(0.5, 0.5, 5),
                InertiaTensor.rowMajor(1_000, 0, 0, 0, 1_000, 0, 0, 0, 1_000))));
        assertEquals(Activity.AWAKE, region.view().body(SHIP).activity());
        region.step(StepInput.of(ForceFrame.of(SHIP, 1, new WorldVector(0, 0, 60 * 20_000))));
        assertEquals(1, region.view().body(SHIP).motion().velocity().z(), 1e-9);
    }

    @Test
    void wearSetByTheCallerMovesNoFace() {
        EngineRegion region = region(BodyCells.builder().box(0, 0, 0, 1, 1, 1, PLATE).build(), List.of());
        region.wear(SHIP, new BlockCell(1, 0, 1), 0.625);
        List<Change> changes = region.step(StepInput.NONE).changes();
        assertTrue(changes.contains(new Change.CellDamaged(1, SHIP, new BlockCell(1, 0, 1), 0.625, CellDepth.NONE)),
                changes::toString);
    }

    @Test
    void anotherForkOfABodyDoesNotSeeWhatIsDoneToTheFirst() {
        EngineBody body = new EngineBody(ship(BodyCells.builder().box(0, 0, 0, 20, 1, 1, PLATE).build(), List.of()),
                TABLE);
        BodyMass before = body.mass();
        EngineBody fork = body.fork();
        fork.remove(new BlockCell(3, 0, 0));
        fork.damage(new BlockCell(4, 0, 0), 0.5, CellDepth.of(BlockFacing.UP, 2));
        body.damage(new BlockCell(20, 1, 1), 0.25, CellDepth.NONE);
        assertEquals(before, body.mass());
        assertEquals(84, body.cellCount());
        assertEquals(PLATE, body.materialAt(3, 0, 0));
        assertEquals(0.0, body.wearAt(4, 0, 0));
        assertEquals(0.0, fork.wearAt(20, 1, 1));
        assertEquals(0.5, fork.wearAt(4, 0, 0));
        assertEquals(83, fork.cellCount());
    }
}
