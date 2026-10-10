package dev.voidcraft.adapter.fabric.space;

import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.RealizationWorld;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link RealizationWorld} over {@code voidcraft:space} (ADR-0109 D7): the one place realized blocks are written
 * and the one place a chunk's residency is kept.
 *
 * <p><b>Tickets are timed and nothing is persisted.</b> {@link #keepResident} takes a region ticket of the mod's
 * own type, which lapses {@link ActivationPolicy#TICKET_LIFESPAN_TICKS} ticks after its last renewal, exactly as
 * the Valkyrien Skies adapter's residency tickets do and for the same reason: releasing a chunk is simply ceasing
 * to renew it, so no unload path has to remember to release one and a crash cannot leave a chunk loaded. Vanilla's
 * forced chunks are <b>not</b> used, because they are saved in the level and a missed release would leak them across
 * restarts. The ticket is at the chunk's own position with no radius, which keeps it loaded to full status
 * without making it a ticking chunk: realized blocks need to be there, not to tick.
 *
 * <p><b>Nothing here loads a chunk.</b> A write or a read first asks the chunk source for a chunk that is already
 * loaded, and a cell in any other chunk is left alone, which is what stops the placer stalling the tick on a chunk
 * read. Blocks are written with client updates and known-shape suppression but no neighbour notification: the
 * placer lays thousands of blocks of inert hull and rock, and none of them has a neighbour that cares.
 *
 * <p>Server thread only.
 */
public final class SpaceRealizationWorld implements RealizationWorld {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space");

    /** Written with client updates and without neighbour updates or shape updates. */
    private static final int WRITE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static final TicketType<ChunkPos> TICKET = TicketType.create("voidcraft_space_content",
            Comparator.comparingLong(ChunkPos::toLong), ActivationPolicy.TICKET_LIFESPAN_TICKS);

    private final ServerLevel level;
    private final Map<SpaceMaterial, BlockState> states = new EnumMap<>(SpaceMaterial.class);
    private final Set<String> unknownItems = new HashSet<>();

    /** @param level the space dimension's level */
    public SpaceRealizationWorld(ServerLevel level) {
        this.level = Objects.requireNonNull(level, "level");
    }

    private BlockState stateOf(SpaceMaterial material) {
        return states.computeIfAbsent(material, unused -> {
            String id = SpaceMaterialIds.of(material);
            return BuiltInRegistries.BLOCK.getOptional(new ResourceLocation(id))
                    .orElseThrow(() -> new IllegalStateException("the block " + id + " for " + material
                            + " is not registered")).defaultBlockState();
        });
    }

    /**
     * Whether a dimension of this height holds a band. Minecraft's {@code getMaxBuildHeight()} is the first {@code y}
     * <b>above</b> the dimension (its {@code min_y + height}), which is what {@link SlabBand#containedIn} takes.
     *
     * @param band a generation's band
     * @param minBuildHeight the dimension's lowest {@code y}
     * @param maxBuildHeightExclusive the dimension's {@code min_y + height}
     * @return whether every {@code y} of the band is in the dimension
     */
    static boolean holds(SlabBand band, int minBuildHeight, int maxBuildHeightExclusive) {
        return band.containedIn(minBuildHeight, maxBuildHeightExclusive);
    }

    @Override
    public boolean holdsBand(SlabBand band) {
        return holds(band, level.getMinBuildHeight(), level.getMaxBuildHeight());
    }

    @Override
    public boolean isResident(int chunkX, int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }

    @Override
    public boolean isAir(int x, int y, int z) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        BlockPos pos = new BlockPos(x, y, z);
        return chunk != null && !level.isOutsideBuildHeight(pos) && chunk.getBlockState(pos).isAir();
    }

    @Override
    public boolean placeIfAir(int x, int y, int z, SpaceMaterial material) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        BlockPos pos = new BlockPos(x, y, z);
        if (chunk == null || level.isOutsideBuildHeight(pos) || !chunk.getBlockState(pos).isAir()) {
            return false;
        }
        return level.setBlock(pos, stateOf(material), WRITE_FLAGS);
    }

    @Override
    public void fillLoot(int x, int y, int z, List<LootStack> stacks) {
        BlockEntity entity = level.getBlockEntity(new BlockPos(x, y, z));
        if (!(entity instanceof Container container)) {
            return;
        }
        int slot = 3;
        for (LootStack stack : stacks) {
            Optional<Item> item = BuiltInRegistries.ITEM.getOptional(new ResourceLocation(stack.itemId()));
            if (item.isEmpty()) {
                if (unknownItems.add(stack.itemId())) {
                    LOGGER.warn("Voidcraft space loot names the item {}, which is not registered; it is left out",
                            stack.itemId());
                }
                continue;
            }
            container.setItem(slot % container.getContainerSize(), new ItemStack(item.get(), stack.count()));
            slot += 7;
        }
        container.setChanged();
    }

    @Override
    public boolean isMaterial(int x, int y, int z, SpaceMaterial material) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        BlockPos pos = new BlockPos(x, y, z);
        return chunk != null && !level.isOutsideBuildHeight(pos)
                && chunk.getBlockState(pos).is(stateOf(material).getBlock());
    }

    @Override
    public void keepResident(int chunkX, int chunkZ) {
        ChunkPos pos = new ChunkPos(chunkX, chunkZ);
        level.getChunkSource().addRegionTicket(TICKET, pos, 0, pos);
    }
}
