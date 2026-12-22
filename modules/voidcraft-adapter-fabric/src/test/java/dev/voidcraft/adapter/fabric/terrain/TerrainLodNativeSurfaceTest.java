package dev.voidcraft.adapter.fabric.terrain;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.SimpleBitStorage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class TerrainLodNativeSurfaceTest {
    @Test
    void nativeHeightmapsPreserveSurfacePaletteAndClearedColumns() {
        var top = new SimpleBitStorage(9, 256);
        top.set(19, 145);
        var floor = new SimpleBitStorage(9, 256);
        floor.set(19, 139);
        var heightmaps = new CompoundTag();
        heightmaps.putLongArray("WORLD_SURFACE", top.getRaw());
        heightmaps.putLongArray("OCEAN_FLOOR", floor.getRaw());
        var sand = new CompoundTag();
        sand.putString("Name", "minecraft:red_sand");
        var palette = new ListTag();
        palette.add(sand);
        var blockStates = new CompoundTag();
        blockStates.put("palette", palette);
        var section = new CompoundTag();
        section.putByte("Y", (byte) 5);
        section.put("block_states", blockStates);
        var sections = new ListTag();
        sections.add(section);
        var chunk = new CompoundTag();
        chunk.put("Heightmaps", heightmaps);
        chunk.put("sections", sections);
        TerrainChunkSurface surface = TerrainChunkSurface.decode(chunk, -64, 384);
        assertNotNull(surface);
        assertEquals(new TerrainChunkSurface.Column(81, 75, "minecraft:red_sand"), surface.at(3, 1));
        assertEquals(new TerrainChunkSurface.Column(-64, -64, "minecraft:void_air"), surface.at(4, 1));
    }

}
