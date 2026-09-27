package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SchematicGeometryTest {

    @Test
    @DisplayName("only faces with nothing beyond them are drawn")
    void exposedFacesOnly() {
        Set<BlockCell> bar = Set.of(new BlockCell(0, 0, 0), new BlockCell(1, 0, 0));
        assertEquals(10, SchematicMesh.exposedFaces(bar).size(), "two cubes side by side hide the pair they share");
        Set<BlockCell> solid = new HashSet<>();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    solid.add(new BlockCell(x, y, z));
                }
            }
        }
        assertEquals(54, SchematicMesh.exposedFaces(solid).size(), "a solid cube shows only its skin");
        solid.remove(new BlockCell(1, 1, 1));
        assertEquals(60, SchematicMesh.exposedFaces(solid).size(), "and a room inside shows its walls");
    }

    @Test
    @DisplayName("the centre lands mid-panel, and the fitted box stays inside it at every turn")
    void projectionFitsThePanel() {
        ModelPoint centre = new ModelPoint(0.0, 3.0, 5.0);
        ModelVector half = new ModelVector(14.0, 6.0, 26.0);
        for (int turn = 0; turn < 24; turn++) {
            double yaw = 2.0 * Math.PI * turn / 24;
            SchematicProjection view = new SchematicProjection(centre, half, 10, 20, 300, 200, yaw, 0.5);
            double[] middle = view.project(centre.x(), centre.y(), centre.z());
            assertEquals(160.0, middle[0], 1.0e-9);
            assertEquals(120.0, middle[1], 1.0e-9);
            for (int corner = 0; corner < 8; corner++) {
                double[] at = view.project(centre.x() + ((corner & 1) == 0 ? -1 : 1) * half.x(),
                        centre.y() + ((corner & 2) == 0 ? -1 : 1) * half.y(),
                        centre.z() + ((corner & 4) == 0 ? -1 : 1) * half.z());
                assertTrue(at[0] >= 10 && at[0] <= 310 && at[1] >= 20 && at[1] <= 220,
                        "turn " + turn + " corner " + corner + " at " + at[0] + "," + at[1]);
            }
        }
    }

    @Test
    @DisplayName("from astern, starboard is on the right, the bow is further away and higher up")
    void projectionOrientation() {
        SchematicProjection view = new SchematicProjection(new ModelPoint(0, 0, 0), new ModelVector(5, 5, 5),
                0, 0, 100, 100, 0.0, 0.4);
        double[] starboard = view.project(3, 0, 0);
        double[] bow = view.project(0, 0, 3);
        double[] stern = view.project(0, 0, -3);
        assertTrue(starboard[0] > 50, "starboard to the right");
        assertTrue(bow[1] < stern[1], "the bow higher on the screen than the stern");
        assertTrue(stern[2] > bow[2], "the stern nearer the viewer");
    }

    @Test
    @DisplayName("the wireframe lies on the bubble and every face gets segments")
    void wireframeOnTheBubble() {
        ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(
                BlockRegion.between(new BlockCell(-13, 0, -21), new BlockCell(13, 9, 26)),
                ShieldFieldGeometry.standard());
        ShieldBubbleShape shape = ShieldBubbleShape.around(field);
        List<ShieldWireframe.Segment> segments = ShieldWireframe.build(shape, field, 5, 6, 32);
        assertEquals(5 * 32 + 6 * 32, segments.size());
        EnumSet<ShieldRegion> seen = EnumSet.noneOf(ShieldRegion.class);
        for (ShieldWireframe.Segment segment : segments) {
            ModelVector d = segment.from().minus(shape.centre());
            double r = Math.pow(d.x() / shape.radii().x(), 2) + Math.pow(d.y() / shape.radii().y(), 2)
                    + Math.pow(d.z() / shape.radii().z(), 2);
            assertEquals(1.0, r, 1.0e-9, "on the ellipsoid");
            seen.add(segment.region());
        }
        assertEquals(EnumSet.allOf(ShieldRegion.class), seen);
    }
}
