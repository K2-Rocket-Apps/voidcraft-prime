package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Two bodies that are put back to where their blocks had room lie against each other as they did then. */
class PutBackTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);

    private static Mover box(long id, int rank, int size, WorldPoint at) {
        LabHull hull = LabHull.box("box", LabTables.block("voidcraft:hull_plating"), size, size, size);
        return new Mover(new EngineBody(BodyStart.hull(new BodyId(id), hull.with(TABLE), BodyMotion.still(at,
                Rotation.IDENTITY)), TABLE), rank, Outside.NONE, false);
    }

    /** Where a corner of one lies in the axes of the other. */
    private static WorldVector corner(Mover one, Mover other) {
        WorldVector apart = one.body.motion().toRegion(new ModelPoint(0, 3, 0)).minus(other.body.motion().pivot());
        Rotation back = other.body.motion().rotation();
        return Turn.turned(new Rotation(-back.x(), -back.y(), -back.z(), back.w()), apart);
    }

    /** A crumb of a wreck that spins at 60 radians a second turns by 14 degrees in a quarter of a step. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSmallWreckThatSpinsDoesNotTurnABigShip(boolean smallFirst) {
        Mover ship = box(1, smallFirst ? 1 : 0, 24, new WorldPoint(-12, -12, -24));
        Mover wreck = box(2, smallFirst ? 0 : 1, 3, new WorldPoint(-1.5, -1.5, 0.1));
        WorldVector before = corner(wreck, ship);
        Rotation turned = Turn.about(0, 1, 0, 14);
        ModelPoint middle = wreck.body.mass().centre();
        WorldPoint at = wreck.body.motion().toRegion(middle).plus(new WorldVector(0.1, 0, -0.1));
        WorldVector arm = BodyMotion.still(WorldPoint.ORIGIN, turned).toRegion(middle).minus(WorldPoint.ORIGIN);
        wreck.body.motion(BodyMotion.still(at.plus(arm.scaled(-1)), turned));
        if (smallFirst) {
            Mover.putBack(wreck, ship);
        } else {
            Mover.putBack(ship, wreck);
        }
        assertEquals(0.0, Turn.degrees(Rotation.IDENTITY, ship.body.motion().rotation()), 1e-4,
                "the ship was turned, in degrees");
        assertTrue(ship.body.motion().pivot().distanceTo(new WorldPoint(-12, -12, -24)) < 0.001,
                () -> "the ship was moved to " + ship.body.motion().pivot());
        assertEquals(0.0, corner(wreck, ship).minus(before).length(), 1e-9, "the wreck does not lie as it did");
    }
}
