package dev.voidcraft.adapter.fabric.planet;

import dev.voidcraft.model.planet.PlanetProfile;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Turns a terrain column's material class into block layers. These are vanilla stand-ins until the Resources epic's
 * regolith, dust and ore blocks exist; the class numbers are {@code tools/planet-terrain}'s MATERIALS table.
 *
 * <p>Mars: rusty dust over terracotta over basalt; cliffs and canyon walls banded in terracotta layers, so Valles
 * Marineris shows strata; water ice and frost under the polar caps. Luna: pale highland regolith, dark mare basalt,
 * and buried ice in the cold polar crater floors.
 */
abstract class PlanetLayers {

    static final int DEFAULT = 0;
    static final int LOWLAND = 1;
    static final int HIGHLAND = 2;
    static final int STEEP = 3;
    static final int POLAR_ICE = 4;
    static final int VOLCANIC = 5;
    static final int BASIN = 6;

    /** @return the block {@code depth} blocks below the column's top, at world height {@code y} */
    abstract BlockState at(int material, int depth, int y);

    static PlanetLayers of(PlanetProfile profile) {
        return switch (profile.id()) {
            case "mars" -> new Mars();
            case "luna" -> new Luna();
            default -> new Luna();
        };
    }

    private static BlockState s(Block block) {
        return block.defaultBlockState();
    }

    private static final class Mars extends PlanetLayers {
        private static final BlockState[] STRATA = {s(Blocks.RED_TERRACOTTA), s(Blocks.ORANGE_TERRACOTTA),
                s(Blocks.TERRACOTTA), s(Blocks.BROWN_TERRACOTTA), s(Blocks.RED_TERRACOTTA),
                s(Blocks.LIGHT_GRAY_TERRACOTTA)};

        @Override
        BlockState at(int material, int depth, int y) {
            if (depth > 24) {
                return y < 0 ? s(Blocks.DEEPSLATE) : s(Blocks.SMOOTH_BASALT);
            }
            return switch (material) {
                case STEEP -> STRATA[Math.floorMod(y / 3, STRATA.length)];
                case POLAR_ICE -> depth < 2 ? s(Blocks.SNOW_BLOCK) : depth < 10 ? s(Blocks.PACKED_ICE)
                        : s(Blocks.RED_TERRACOTTA);
                case VOLCANIC -> depth < 1 ? s(Blocks.RED_SAND) : depth < 6 ? s(Blocks.BASALT) : s(Blocks.BLACKSTONE);
                case LOWLAND -> depth < 1 ? s(Blocks.RED_SAND) : depth < 3 ? s(Blocks.BROWN_TERRACOTTA)
                        : s(Blocks.SMOOTH_BASALT);
                case BASIN -> depth < 3 ? s(Blocks.RED_SAND) : depth < 8 ? s(Blocks.TERRACOTTA)
                        : s(Blocks.SMOOTH_BASALT);
                default -> depth < 1 ? s(Blocks.RED_SAND) : depth < 5 ? s(Blocks.RED_TERRACOTTA)
                        : s(Blocks.RED_SANDSTONE);
            };
        }
    }

    private static final class Luna extends PlanetLayers {
        @Override
        BlockState at(int material, int depth, int y) {
            if (depth > 20) {
                return y < 0 ? s(Blocks.DEEPSLATE) : s(Blocks.STONE);
            }
            return switch (material) {
                case LOWLAND, BASIN -> depth < 2 ? s(Blocks.GRAY_CONCRETE) : s(Blocks.SMOOTH_BASALT);
                case STEEP -> depth < 1 ? s(Blocks.TUFF) : s(Blocks.ANDESITE);
                case POLAR_ICE -> depth < 2 ? s(Blocks.GRAY_CONCRETE) : depth < 7 ? s(Blocks.PACKED_ICE)
                        : s(Blocks.STONE);
                default -> depth < 2 ? s(Blocks.LIGHT_GRAY_CONCRETE) : s(Blocks.ANDESITE);
            };
        }
    }
}
