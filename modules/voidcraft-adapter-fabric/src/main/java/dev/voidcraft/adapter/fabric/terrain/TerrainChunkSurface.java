package dev.voidcraft.adapter.fabric.terrain;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** An immutable summary of a real chunk. Capture happens on the server thread; decode uses saved NBT. */
public final class TerrainChunkSurface {
    private static final int COLUMNS = 256;
    private final Column[] columns;

    private TerrainChunkSurface(Column[] columns) {
        this.columns = columns;
    }

    public Column at(int x, int z) {
        return columns[(z & 15) * 16 + (x & 15)];
    }

    static TerrainChunkSurface capture(LevelChunk chunk) {
        Column[] columns = new Column[COLUMNS];
        var pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < COLUMNS; i++) {
            int x = chunk.getPos().getMinBlockX() + (i & 15);
            int z = chunk.getPos().getMinBlockZ() + (i >> 4);
            int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) + 1;
            int floor = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z) + 1;
            var block = chunk.getBlockState(pos.set(x, top - 1, z)).getBlock();
            columns[i] = new Column(top, floor, BuiltInRegistries.BLOCK.getKey(block).toString());
        }
        return new TerrainChunkSurface(columns);
    }

    public static TerrainChunkSurface decode(CompoundTag data, int minHeight, int height) {
        var heightmaps = data.getCompound("Heightmaps");
        long[] surfaceData = heightmaps.getLongArray("WORLD_SURFACE");
        if (surfaceData.length == 0) {
            return null;
        }
        int bits = Mth.ceillog2(height + 1);
        var tops = new SimpleBitStorage(bits, COLUMNS, surfaceData);
        long[] floorData = heightmaps.getLongArray("OCEAN_FLOOR");
        var floors = floorData.length == 0 ? tops : new SimpleBitStorage(bits, COLUMNS, floorData);
        var sections = new Section[height / 16];
        int lowest = Math.floorDiv(minHeight, 16);
        for (Tag raw : data.getList("sections", Tag.TAG_COMPOUND)) {
            var section = (CompoundTag) raw;
            int index = section.getByte("Y") - lowest;
            if (index >= 0 && index < sections.length) {
                sections[index] = Section.decode(section.getCompound("block_states"));
            }
        }
        Column[] columns = new Column[COLUMNS];
        for (int i = 0; i < COLUMNS; i++) {
            int top = tops.get(i);
            if (top == 0) {
                columns[i] = new Column(minHeight, minHeight, "minecraft:void_air");
                continue;
            }
            if (top > height) {
                return null;
            }
            Section section = sections[(top - 1) / 16];
            if (section == null) {
                return null;
            }
            String name = section.name(((top - 1) & 15) * 256 + i);
            if (name == null) {
                return null;
            }
            columns[i] = new Column(minHeight + top, minHeight + Math.min(top, floors.get(i)), name);
        }
        return new TerrainChunkSurface(columns);
    }

    public record Column(int top, int floor, String blockId) { }

    private record Section(String[] palette, SimpleBitStorage indices) {
        static Section decode(CompoundTag states) {
            var entries = states.getList("palette", Tag.TAG_COMPOUND);
            if (entries.isEmpty() || entries.size() > 4096) {
                return null;
            }
            String[] palette = new String[entries.size()];
            for (int i = 0; i < palette.length; i++) {
                palette[i] = entries.getCompound(i).getString("Name");
            }
            var indices = palette.length == 1 ? null : new SimpleBitStorage(
                    Math.max(4, Mth.ceillog2(palette.length)), 4096, states.getLongArray("data"));
            return new Section(palette, indices);
        }

        String name(int index) {
            int value = indices == null ? 0 : indices.get(index);
            return value < palette.length && !palette[value].isEmpty() ? palette[value] : null;
        }
    }
}
