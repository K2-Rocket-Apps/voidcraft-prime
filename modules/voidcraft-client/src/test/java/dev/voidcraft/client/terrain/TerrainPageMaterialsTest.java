package dev.voidcraft.client.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.terrain.TerrainPageWire;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Issue #1002: the server's material codes are the client mesh's materials, in order.
 *
 * <p>Red if either list is reordered or grows without the other: a server's sand would be drawn as snow.
 */
class TerrainPageMaterialsTest {

    @Test
    void theWireNamesTheMeshMaterialsInOrder() {
        assertEquals(Arrays.stream(TerrainLodMesh.Material.values()).map(Enum::name).toList(),
                TerrainPageWire.MATERIALS);
    }
}
