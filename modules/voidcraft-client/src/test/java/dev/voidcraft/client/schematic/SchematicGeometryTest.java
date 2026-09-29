package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The shield bubble's wireframe. The hull's surface and the camera that draws everything have their own
 * tests since ADR-0084: {@code HullMesherTest} and {@code HoloCameraTest}.
 */
class SchematicGeometryTest {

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
