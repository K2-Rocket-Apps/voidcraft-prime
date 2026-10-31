package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.appearance.AppearanceStates;
import dev.voidcraft.model.appearance.AppearanceFilter;
import dev.voidcraft.model.appearance.AppearanceOperation;
import dev.voidcraft.model.appearance.AppearanceSelection;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The panel's estimate of what a request would change, from the blocks this client holds: the same rules and the
 * same nearest-first order the server applies, so the count and the preview are what the server will do unless the
 * world changes first or a block is protected (which only the server knows).
 */
final class AppearancePreview {

    /**
     * @param cells how many cells the selection covers
     * @param changes how many blocks would change
     * @param overlay what each would look like, keyed by {@link BlockPos#asLong}; null values show the block's own
     *     look
     */
    record Estimate(int cells, int changes, Long2ObjectOpenHashMap<BlockState> overlay) {
    }

    private AppearancePreview() {
    }

    /**
     * @param level the client level
     * @param selection the selection
     * @param operation apply or restore
     * @param filter which blocks
     * @param target the anchor's block, for the filter
     * @param appearance the block to wear, or null to restore
     * @param limit the most blocks to change, 0 for all
     * @return the estimate
     */
    static Estimate estimate(Level level, AppearanceSelection selection, AppearanceOperation operation,
            AppearanceFilter filter, Block target, Block appearance, int limit) {
        int[] offsets = selection.orderedOffsets();
        Long2ObjectOpenHashMap<BlockState> overlay = new Long2ObjectOpenHashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int changes = 0;
        for (int packed : offsets) {
            if (limit > 0 && changes >= limit) {
                break;
            }
            pos.set(selection.anchor().x() + AppearanceSelection.offsetX(packed),
                    selection.anchor().y() + AppearanceSelection.offsetY(packed),
                    selection.anchor().z() + AppearanceSelection.offsetZ(packed));
            if (!level.isLoaded(pos) || level.isOutsideBuildHeight(pos)) {
                continue;
            }
            BlockState real = level.getBlockState(pos);
            BlockState worn = ClientAppearances.wornAt(pos);
            if (filter == AppearanceFilter.MATCHING_TARGET && real.getBlock() != target) {
                continue;
            }
            if (operation == AppearanceOperation.RESTORE) {
                if (worn != null) {
                    overlay.put(pos.asLong(), null);
                    changes++;
                }
                continue;
            }
            if (!AppearanceStates.canRestyle(real) || appearance == null) {
                continue;
            }
            if (appearance == real.getBlock()) {
                if (worn != null) {
                    overlay.put(pos.asLong(), null);
                    changes++;
                }
                continue;
            }
            if (worn != null && worn.getBlock() == appearance) {
                continue;
            }
            overlay.put(pos.asLong(), appearance.defaultBlockState());
            changes++;
        }
        return new Estimate(offsets.length, changes, overlay);
    }
}
