package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Where on her deck somebody a ship's field holds is taken to stand, at logout and when a block is put there. */
class VsHeldCrewTest {

    private static final double EYE_HEIGHT = 1.62;
    private static final Vector3d FEET = new Vector3d(1_000_003.5, 65, 1_000_000.5);

    /** Her pose when she is this far along at 100 m/s, turned and rolled. */
    private static Matrix4d pose(double seconds) {
        return new Matrix4d().translate(120 + 100 * seconds, 80, -40).rotateY(0.7).rotateZ(0.5)
                .translate(-1_000_000.5, -64, -1_000_000.5);
    }

    private static Vector3d eyes(Matrix4d shipToWorld) {
        return shipToWorld.transformPosition(new Vector3d(FEET).add(0, EYE_HEIGHT, 0));
    }

    @Test
    void theyStandWhereTheServerLastAcceptedNotWhereSheHasFlownFromSince() {
        // Seen live: the player's copy was placed by one pose of hers, and the save read it through the next.
        CrewFooting accepted = new CrewFooting(7, Optional.of(new ModelPoint(FEET.x, FEET.y, FEET.z)));
        Vector3d feet = VsHeldCrew.feet(accepted, pose(1 / 60.0).invert(), eyes(pose(0)), EYE_HEIGHT);
        assertEquals(0, feet.distance(FEET), 1e-6, "blocks from where they stand on her deck");
    }

    @Test
    void whenTheServerHasAcceptedNothingTheirPlaceInTheWorldDecides() {
        Vector3d feet = VsHeldCrew.feet(new CrewFooting(7, Optional.empty()), pose(0).invert(), eyes(pose(0)),
                EYE_HEIGHT);
        assertEquals(0, feet.distance(FEET), 1e-6, "their feet hang under their eyes along her up");
    }
}
