package dev.voidcraft.adapter.fabric.client.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class StaticMeshModelTest {

    @Test
    void exactGridNarrowTriangleKeepsFiniteOutwardNormal() throws ReflectiveOperationException {
        // The integer-grid cross product is (0,0,1); float products cancel with default JOML settings.
        var face = new StaticMeshData.Face(List.of(0, 1, 2),
                List.of(new StaticMeshData.Uv(0, 0), new StaticMeshData.Uv(16, 0),
                        new StaticMeshData.Uv(0, 16)), "voidcraft:block/machinery", null);
        var data = new StaticMeshData(List.of(
                new StaticMeshData.Vertex(0, 0, 0),
                new StaticMeshData.Vertex(16383.0 / 1024, 16382.0 / 1024, 0),
                new StaticMeshData.Vertex(16, 16383.0 / 1024, 0)),
                List.of(face), "voidcraft:block/machinery");
        var method = StaticMeshModel.class.getDeclaredMethod("normal", StaticMeshData.class, StaticMeshData.Face.class);
        method.setAccessible(true);

        Vector3f normal = (Vector3f) method.invoke(null, data, face);

        assertTrue(Float.isFinite(normal.x()) && Float.isFinite(normal.y()) && Float.isFinite(normal.z()),
                "valid exact-grid geometry must not produce a NaN normal");
        assertEquals(0.0f, normal.x(), 0.000001f);
        assertEquals(0.0f, normal.y(), 0.000001f);
        assertEquals(1.0f, normal.z(), 0.000001f);
    }
}
