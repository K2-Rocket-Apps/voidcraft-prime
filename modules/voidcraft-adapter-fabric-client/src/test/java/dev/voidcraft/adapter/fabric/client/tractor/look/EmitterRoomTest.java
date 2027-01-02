package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** How wide an emitter stands, and which way up. */
class EmitterRoomTest {

    /** Its raised arms may show this far out of its block, blocks. */
    private static final float OUT = 0.1f;
    /** Its bolts go this far into the hull it is fixed to, where nobody sees them. */
    private static final float FOOT = 0.13f;
    private static final int[][] WAYS = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    private static EmitterModel graviton() throws IOException {
        try (InputStream stream = EmitterRoomTest.class.getResourceAsStream(
                "/assets/voidcraft/tractor/graviton.emitter")) {
            return EmitterModel.read(stream);
        }
    }

    private static List<Vector3f> corners(EmitterModel.Mesh mesh) {
        List<Vector3f> corners = new ArrayList<>();
        for (int i = 0; i < mesh.places().length; i += 3) {
            corners.add(new Vector3f(mesh.places()[i], mesh.places()[i + 1], mesh.places()[i + 2]));
        }
        return corners;
    }

    private static GravitonPose.State open(double open, double sinceTripped) {
        return new GravitonPose.State(open, -1.0, false, false, 0.0, false, false, 0.0, 0.0, sinceTripped, false, 1.0);
    }

    /** The owner saw emitters of one ship in different sizes, 1 to 7 blocks wide, and the largest hid the hull. */
    @Test
    void itsMetalStaysInsideItsOwnBlockWhereverItFaces() throws IOException {
        EmitterModel model = graviton();
        for (int[] way : WAYS) {
            Matrix4f stand = EmitterRoom.stand(way[0], way[1], way[2]);
            for (GravitonPose.State state : List.of(GravitonPose.State.SHUT, open(0.0, -1.0), open(1.0, -1.0),
                    open(1.0, 0.0))) {
                GravitonPose pose = GravitonPose.of(state, 3.0, 1.0);
                for (GravitonPose.Part part : pose.parts()) {
                    Matrix4f at = new Matrix4f(stand).mul(part.at());
                    for (Vector3f corner : corners(model.parts().get(part.name())[0])) {
                        Vector3f there = at.transformPosition(corner);
                        for (int i = 0; i < 3; i++) {
                            assertTrue(there.get(i) > (way[i] > 0 ? -FOOT : -OUT)
                                    && there.get(i) < 1.0f + (way[i] < 0 ? FOOT : OUT),
                                    part.name() + " reaches " + there + " facing " + List.of(way[0], way[1], way[2]));
                        }
                    }
                }
            }
        }
    }

    @Test
    void itFillsItsBlockAndIsNotATinyThingInIt() throws IOException {
        float least = 1.0f;
        float most = 0.0f;
        Matrix4f stand = EmitterRoom.stand(0, 1, 0);
        for (Vector3f corner : corners(graviton().parts().get("E_body")[0])) {
            float x = stand.transformPosition(corner).x;
            least = Math.min(least, x);
            most = Math.max(most, x);
        }
        assertEquals(1.0f, most - least, 0.1f);
    }

    @Test
    void itStandsOnItsOwnBlocksFloorAndLooksWhereTheBlockFaces() {
        Set<String> seen = new HashSet<>();
        for (int[] way : WAYS) {
            Matrix4f stand = EmitterRoom.stand(way[0], way[1], way[2]);
            Vector3f foot = stand.transformPosition(new Vector3f());
            Vector3f top = stand.transformPosition(new Vector3f(0.0f, 1.0f, 0.0f));
            for (int i = 0; i < 3; i++) {
                assertEquals(0.5f - 0.5f * way[i], foot.get(i), 1e-5f);
                assertEquals(0.5f + 0.5f * way[i], top.get(i), 1e-5f);
            }
            assertTrue(stand.determinant() > 0.0f, "not mirrored");
            seen.add(top.toString());
        }
        assertEquals(6, seen.size());
    }

    @Test
    void nearItIsWholeAndFarOffItIsLight() {
        assertEquals(0, EmitterRoom.level(10.0));
        assertEquals(1, EmitterRoom.level(30.0));
        assertEquals(2, EmitterRoom.level(150.0));
    }
}
