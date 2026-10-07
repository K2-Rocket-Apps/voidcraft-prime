package dev.voidcraft.adapter.fabric.space;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;

/**
 * Tells the runtime when a player changes, or is about to change, a block in {@code voidcraft:space}
 * (ADR-0109 D7), so that a realized object a player touched can be marked modified.
 *
 * <p>Two Fabric events, no mixin: a player <b>breaking</b> a block (after it is broken), and a player
 * <b>using</b> a block, which is how they place against one and how they open a chest. For a use, both the
 * block clicked and the cell a placement would fill are reported. That is a superset on purpose: marking an
 * object modified that nobody really changed is safe, and missing one that was changed is not, because a later
 * issue may de-realize the untouched ones. What it does not see is a block changed by an explosion, a piston or a
 * command; the guide says so.
 *
 * <p>Registered once for the process; the sink is replaced when a server starts and cleared when it stops.
 */
public final class SpaceFootprintWatch {

    /** Where a touched block is reported. */
    @FunctionalInterface
    public interface BlockTouchSink {

        /**
         * @param x the block's {@code x}
         * @param y the block's {@code y}
         * @param z the block's {@code z}
         */
        void touched(int x, int y, int z);
    }

    private static volatile BlockTouchSink sink;
    private static boolean registered;

    private SpaceFootprintWatch() {
    }

    /**
     * @param newSink where touches go; null to stop reporting
     */
    public static synchronized void install(BlockTouchSink newSink) {
        sink = newSink;
        if (registered) {
            return;
        }
        registered = true;
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> report(level, pos));
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            report(level, hit.getBlockPos());
            report(level, hit.getBlockPos().relative(hit.getDirection()));
            return InteractionResult.PASS;
        });
    }

    private static void report(Level level, BlockPos pos) {
        BlockTouchSink current = sink;
        if (current != null && !level.isClientSide && level.dimension().equals(SpaceDimension.LEVEL)) {
            current.touched(pos.getX(), pos.getY(), pos.getZ());
        }
    }
}
