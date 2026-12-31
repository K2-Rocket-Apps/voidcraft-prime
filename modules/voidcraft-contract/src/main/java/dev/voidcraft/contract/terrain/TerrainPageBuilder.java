package dev.voidcraft.contract.terrain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds one {@link TerrainPageWire.Page} from what the server knows of each sample's column (Issue #1002). Pure: the
 * server supplies the columns; this decides the materials and the biome palette, and refuses nothing it is given
 * except by marking a column it has no surface for {@link TerrainPageWire#UNKNOWN}.
 */
public final class TerrainPageBuilder {
    /** The biome a page names for a column it knows nothing of. */
    public static final String UNKNOWN_BIOME = "minecraft:plains";

    private TerrainPageBuilder() {
    }

    /**
     * One column as the server knows it.
     *
     * @param surface the height of the top of its top block (the first air above it)
     * @param blockId its top block's id
     * @param biomeId its biome's id
     */
    public record Column(int surface, String blockId, String biomeId) {

        public Column {
            Objects.requireNonNull(blockId, "blockId");
            Objects.requireNonNull(biomeId, "biomeId");
        }
    }

    /** What the server knows of one block column. */
    @FunctionalInterface
    public interface Columns {
        /**
         * @return the column, or null when the server has no surface for it
         * @throws InterruptedException when the work is cancelled
         */
        Column at(int blockX, int blockZ) throws InterruptedException;
    }

    /**
     * @param key the page
     * @param columns what the server knows
     * @return the page
     * @throws InterruptedException when cancelled
     */
    public static TerrainPageWire.Page build(TerrainPageWire.PageKey key, Columns columns)
            throws InterruptedException {
        int side = TerrainPageWire.side(key.level());
        int spacing = TerrainPageWire.spacing(key.level());
        short[] heights = new short[side * side];
        byte[] materials = new byte[side * side];
        byte[] biomes = new byte[side * side];
        List<String> palette = new ArrayList<>();
        Map<String, Integer> indices = new HashMap<>();
        for (int row = 0; row < side; row++) {
            for (int column = 0; column < side; column++) {
                // The last row and column are the next page's first, clamped into it by one block.
                int x = key.minX() + Math.min(column * spacing, TerrainPageWire.PAGE_BLOCKS);
                int z = key.minZ() + Math.min(row * spacing, TerrainPageWire.PAGE_BLOCKS);
                Column known = columns.at(x, z);
                int index = row * side + column;
                String biome;
                if (known == null) {
                    heights[index] = 0;
                    materials[index] = (byte) TerrainPageWire.UNKNOWN;
                    biome = UNKNOWN_BIOME;
                } else {
                    heights[index] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, known.surface()));
                    materials[index] = (byte) TerrainPageWire.materialOf(known.blockId());
                    biome = known.biomeId().isEmpty()
                            || known.biomeId().length() > TerrainPageWire.MAX_ID_BYTES / 2 ? UNKNOWN_BIOME
                            : known.biomeId();
                }
                Integer at = indices.get(biome);
                if (at == null) {
                    if (palette.size() == TerrainPageWire.MAX_PALETTE) {
                        at = 0; // a page of more than 64 biomes names its first for the rest
                    } else {
                        at = palette.size();
                        palette.add(biome);
                        indices.put(biome, at);
                    }
                }
                biomes[index] = (byte) (int) at;
            }
        }
        return new TerrainPageWire.Page(key, palette, heights, materials, biomes);
    }
}
