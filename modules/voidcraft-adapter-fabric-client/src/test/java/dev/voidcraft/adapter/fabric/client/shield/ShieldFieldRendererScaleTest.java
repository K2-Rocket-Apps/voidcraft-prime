package dev.voidcraft.adapter.fabric.client.shield;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.shield.ShieldBubbleGeometry;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class ShieldFieldRendererScaleTest {

    @Test
    void flareBudgetLimitsOnlyDecorativeFlaresAcrossShips() {
        assertTrue(ShieldFieldRenderer.flareCount(4, 6) == 4);
        assertTrue(ShieldFieldRenderer.flareCount(4, 2) == 2);
        assertTrue(ShieldFieldRenderer.flareCount(4, 0) == 0);
    }

    @Test
    void tempestUsesTheSameFullBubbleAsServerCollision() {
        BlockRegion tempest = BlockRegion.between(
                new BlockCell(-67, 1, -84), new BlockCell(66, 85, 174));
        ShieldBubbleShape collision = ShieldBubbleShape.around(
                ShieldFieldGeometry.fittedTo(tempest, ShieldFieldGeometry.standard()));

        assertTrue(collision.radii().z() > 200.0);
        ShieldBubbleSpec collapse = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.COLLAPSE,
                ShieldRegion.FORWARD, collision.surface(0, 0, 1), 0.5, 1.0, 1.0, 0.0, 1.0,
                0xFFFFFFFF, 0xFFFFFFFF);
        List<ShieldBubbleGeometry.Vertex> vertices = ShieldBubbleGeometry.build(
                new Matrix4d(), collision, List.of(collapse), new Vector3d());
        assertFalse(vertices.isEmpty());
        assertTrue(vertices.stream().mapToDouble(ShieldBubbleGeometry.Vertex::x).min().orElseThrow()
                < -0.8 * collision.radii().x());
        assertTrue(vertices.stream().mapToDouble(ShieldBubbleGeometry.Vertex::x).max().orElseThrow()
                > 0.8 * collision.radii().x());
        assertTrue(vertices.stream().mapToDouble(ShieldBubbleGeometry.Vertex::z).min().orElseThrow()
                < collision.centre().z() - 0.8 * collision.radii().z());
        assertTrue(vertices.stream().mapToDouble(ShieldBubbleGeometry.Vertex::z).max().orElseThrow()
                > collision.centre().z() + 0.8 * collision.radii().z());
    }

    @Test
    void coscoDrawsHerWholeBubbleWhereTheServerMeetsShots() {
        // Her bubble's longest radius is about 450 m. It used to be drawn as 14 m domes on her skin,
        // a different layer from the one the server absorbed at; it is now the same full shape.
        BlockRegion cosco = BlockRegion.between(
                new BlockCell(-133, 1, -172), new BlockCell(132, 156, 350));
        ShieldBubbleShape collision = ShieldBubbleShape.around(
                ShieldFieldGeometry.fittedTo(cosco, ShieldFieldGeometry.standard()));
        ShieldBubbleSpec hit = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.COLLAPSE,
                ShieldRegion.FORWARD, collision.surface(0, 0, 1), 0.5, 1.0, 1.0, 0.0, 1.0,
                0xFFFFFFFF, 0xFFFFFFFF);

        List<ShieldBubbleGeometry.Vertex> vertices = ShieldBubbleGeometry.build(
                new Matrix4d(), collision, List.of(hit), new Vector3d());

        assertTrue(collision.radii().z() > 400.0);
        assertTrue(vertices.stream().mapToDouble(ShieldBubbleGeometry.Vertex::z).max().orElseThrow()
                > collision.centre().z() + 0.8 * collision.radii().z(),
                "the forward face is drawn out on her bubble, not on her hull");
    }
}
