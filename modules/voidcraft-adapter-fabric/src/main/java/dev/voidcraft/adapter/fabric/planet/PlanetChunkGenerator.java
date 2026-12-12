package dev.voidcraft.adapter.fabric.planet;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.PlanetProfiles;
import dev.voidcraft.model.planet.SurfaceSource;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;

/**
 * {@code voidcraft:planet}: ADR-0176 D4's data-driven surface generator. The dimension's JSON names a biome source
 * and a planet profile id; every column comes from the profile's {@link SurfaceSource}, which is pure, so the same
 * chunk is the same on every server with the same terrain set (the composition root supplies it through
 * {@link PlanetSurfaces}). Gutters between face charts and everything outside the atlas stay air.
 *
 * <p>Nothing here decides height or material: it only turns a column's top Y and material class into block layers
 * ({@link PlanetLayers}).
 */
public final class PlanetChunkGenerator extends ChunkGenerator {

    public static final Codec<PlanetChunkGenerator> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(g -> g.biomeSource),
            Codec.STRING.fieldOf("profile").forGetter(g -> g.profile.id())
    ).apply(instance, PlanetChunkGenerator::new));

    private final PlanetProfile profile;
    private final PlanetLayers layers;

    public PlanetChunkGenerator(BiomeSource biomeSource, String profileId) {
        super(biomeSource);
        this.profile = PlanetProfiles.byId(profileId).orElseThrow(
                () -> new IllegalArgumentException("unknown planet profile " + profileId));
        this.layers = PlanetLayers.of(profile);
    }

    public PlanetProfile profile() {
        return profile;
    }

    private SurfaceSource terrain() {
        return PlanetSurfaces.of(profile);
    }

    @Override
    protected Codec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Executor executor, Blender blender, RandomState random,
            StructureManager structures, ChunkAccess chunk) {
        return CompletableFuture.supplyAsync(() -> fill(chunk), executor);
    }

    private ChunkAccess fill(ChunkAccess chunk) {
        SurfaceSource terrain = terrain();
        Heightmap ocean = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        Heightmap surface = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        int minY = Math.max(chunk.getMinBuildHeight(), profile.minY());
        LevelChunkSection[] sections = chunk.getSections();
        for (LevelChunkSection section : sections) {
            section.acquire();
        }
        try {
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    Optional<SurfaceSource.Column> found = terrain.column(baseX + lx, baseZ + lz);
                    if (found.isEmpty()) {
                        continue;
                    }
                    SurfaceSource.Column column = found.orElseThrow();
                    int top = Math.min(column.surfaceY(), chunk.getMaxBuildHeight() - 1);
                    for (int y = minY; y <= top; y++) {
                        BlockState state = y == minY ? Blocks.BEDROCK.defaultBlockState()
                                : layers.at(column.material(), top - y, y);
                        int index = chunk.getSectionIndex(y);
                        sections[index].setBlockState(lx, y & 15, lz, state, false);
                    }
                    BlockState topState = layers.at(column.material(), 0, top);
                    ocean.update(lx, top, lz, topState);
                    surface.update(lx, top, lz, topState);
                }
            }
        } finally {
            for (LevelChunkSection section : sections) {
                section.release();
            }
        }
        return chunk;
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random) {
        return terrain().column(x, z).map(c -> c.surfaceY() + 1).orElse(level.getMinBuildHeight());
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor level, RandomState random) {
        int min = level.getMinBuildHeight();
        BlockState[] states = new BlockState[level.getHeight()];
        Optional<SurfaceSource.Column> found = terrain().column(x, z);
        for (int i = 0; i < states.length; i++) {
            int y = min + i;
            if (found.isPresent() && y <= found.orElseThrow().surfaceY()) {
                SurfaceSource.Column c = found.orElseThrow();
                states[i] = y == min ? Blocks.BEDROCK.defaultBlockState()
                        : layers.at(c.material(), c.surfaceY() - y, y);
            } else {
                states[i] = Blocks.AIR.defaultBlockState();
            }
        }
        return new NoiseColumn(min, states);
    }

    @Override
    public void addDebugScreenInfo(List<String> lines, RandomState random, BlockPos pos) {
        terrain().column(pos.getX(), pos.getZ()).ifPresentOrElse(c -> lines.add(String.format(
                "Planet %s: %s s=%.4f t=%.4f, real height %.0f m, material %d (%s)", profile.id(), c.face(), c.s(),
                c.t(), c.realMetres(), c.material(), terrain().describe())),
                () -> lines.add("Planet " + profile.id() + ": between face charts"));
    }

    @Override
    public void applyCarvers(WorldGenRegion region, long seed, RandomState random, BiomeManager biomes,
            StructureManager structures, ChunkAccess chunk, GenerationStep.Carving step) {
        // No caves yet: planet caves (lava tubes on Mars and the Moon) are a later issue.
    }

    @Override
    public void buildSurface(WorldGenRegion region, StructureManager structures, RandomState random,
            ChunkAccess chunk) {
        // Surface layers are written in fillFromNoise from the material class.
    }

    @Override
    public void spawnOriginalMobs(WorldGenRegion region) {
        // Nothing lives on Luna or Mars.
    }

    @Override
    public int getGenDepth() {
        return profile.height();
    }

    @Override
    public int getSeaLevel() {
        return profile.minY();
    }

    @Override
    public int getMinY() {
        return profile.minY();
    }
}
