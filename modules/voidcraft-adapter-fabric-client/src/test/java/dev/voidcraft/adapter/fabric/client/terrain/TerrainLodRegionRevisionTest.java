package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerrainLodRegionRevisionTest {
    @Test
    void savedRegionChangeFindsTheResidentMeshEvenWithoutCameraMovement(@TempDir Path world) throws Exception {
        var snapshot = new IntegratedTerrainSnapshot(null, null, null, world, "",
                new IntegratedTerrainSnapshot.LiveSurfaces());
        var source = new SavedTerrain(snapshot);
        var adjacent = new Tile(-16, 0, 16);
        var far = new Tile(5120, 0, 512);
        long adjacentBefore = source.revision(adjacent);
        long farBefore = source.revision(far);
        var expected = Map.of(adjacent, adjacentBefore, far, farBefore);
        assertEquals(Map.of(), source.changed(expected, () -> { }));

        Path region = world.resolve("region/r.0.0.mca");
        Files.createDirectories(region.getParent());
        Files.write(region, new byte[8192]);
        assertEquals(Map.of(adjacent, adjacentBefore), source.changed(expected, () -> { }));
        assertEquals(Map.of(), source.changed(Map.of(adjacent, source.revision(adjacent), far, farBefore), () -> { }));
    }
}
