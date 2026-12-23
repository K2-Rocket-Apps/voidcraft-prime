package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TABLE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.add;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.region;
import static dev.voidcraft.engine.contact.Small.run;
import static dev.voidcraft.engine.contact.Small.worn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Bodies that lie on each other on the ground. The lowest one bears them all, and what bears her is the ground: none of
 * them gets anywhere without work.
 */
class PileTest {

    private static final int SECOND = 60;

    private static BodyMotion down(double x, double y, double z) {
        return BodyMotion.still(new WorldPoint(x, y, z), Rotation.IDENTITY).moving(new WorldVector(0, -0.5, 0));
    }

    private static double height(EngineRegion region, BodyId body) {
        return region.view().body(body).motion().pivot().y();
    }

    /** A plate of 8 by 8, a smaller block on one half of it and one on top of that, all set down at half a metre. */
    @Test
    void aPileDoesNotSinkIntoTheRockItLiesOn() {
        EngineRegion region = region(LabGround.rock(TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 8, 2, 8), down(0, 0.02, 0));
        add(region, TWO, BodyKind.HULL, box(PLATE, 4, 2, 4), down(3, 2.04, 1));
        add(region, THREE, BodyKind.HULL, box(PLATE, 2, 2, 2), down(4, 4.06, 2));
        List<StepResult> landing = run(region, StepInput.NONE, 5 * SECOND);
        double[] then = {height(region, ONE), height(region, TWO), height(region, THREE)};
        List<StepResult> lying = run(region, StepInput.NONE, 20 * SECOND);
        BodyId[] ids = {ONE, TWO, THREE};
        for (int body = 0; body < 3; body++) {
            double moved = height(region, ids[body]) - then[body];
            assertEquals(0.0, moved, 1e-3, ids[body] + " moved " + moved + " up in 20 seconds");
            assertEquals(0.0, worn(lying, ids[body]), 1e-3, ids[body] + " is worn by lying still");
        }
        assertTrue(then[0] > -0.2 && worn(landing, ONE) < 1.0, () -> "the lowest one landed at " + then[0]);
    }
}
