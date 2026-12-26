package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A wreck that tumbles in space, pushed by nobody, keeps the energy and the turning it has. */
class TumbleTest {

    /** A corner hit gives a wreck of a few blocks 30 radians a second. Three minutes are 10,800 steps. */
    @ParameterizedTest
    @CsvSource({"1, 1, 4, 3", "1, 1, 4, 10", "1, 1, 4, 30", "2, 3, 5, 10", "2, 3, 5, 30", "5, 5, 12, 10",
        "5, 5, 12, 30"})
    void aWreckThatTumblesDoesNotGainEnergy(int x, int y, int z, double spin) {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.WRECK, box(PLATE, x, y, z), new BodyMotion(WorldPoint.ORIGIN,
                Rotation.IDENTITY, WorldVector.ZERO, new WorldVector(0.6 * spin, 0.64 * spin, 0.48 * spin)));
        WorldVector turning = turning(region);
        double energy = energy(region);
        for (int step = 0; step < 10_800; step++) {
            region.step(StepInput.NONE);
        }
        assertEquals(0.0, turning(region).minus(turning).length() / turning.length(), 1e-9);
        assertEquals(1.0, energy(region) / energy, 0.01);
    }

    private static WorldVector turning(EngineRegion region) {
        BodyView body = region.view().body(ONE);
        Rotation rotation = body.motion().rotation();
        return rotation.rotate(body.mass().inertia().times(rotation.unrotate(body.motion().spin())));
    }

    private static double energy(EngineRegion region) {
        BodyView body = region.view().body(ONE);
        ModelVector spin = body.motion().rotation().unrotate(body.motion().spin());
        return 0.5 * body.mass().inertia().times(spin).dot(spin);
    }
}
