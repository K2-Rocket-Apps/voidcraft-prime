package dev.voidcraft.adapter.fabric.match;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;

/**
 * Nobody breaks or places a block on a match ship or in a match's arena (Issue #314, ADR-0120 D8, ADR-0123 D5).
 *
 * <p>Adventure already keeps a participant's hands off blocks (ADR-0122 D5). This is the guard that does not depend on
 * a game mode: it covers every player, a participant or not, Survival or Creative, so a bystander cannot dig into a
 * match ship or build in its arena either. It refuses only breaking and placing. Right-clicking a console, a door or
 * a repair tool on a block is not placing a block, so the station pipeline and the repair gate still decide those, as
 * the ADR allows.
 *
 * <p>Which blocks are guarded is the composition root's {@link Rule}: the arena's volume and every block a match ship
 * owns. With no rule installed, or a rule that guards nothing (no match), every callback passes at once. Global Fabric
 * callbacks, registered once per process; server thread only.
 */
public final class MatchBlockGuard {

    /** Which world blocks a match holds right now. */
    @FunctionalInterface
    public interface Rule {

        /**
         * @param dimension the block's dimension
         * @param cell the block
         * @return true when no player may break it or place a block into it
         */
        boolean guards(DimensionKey dimension, BlockCell cell);
    }

    /** The translation key of the line a refused player sees above the hotbar. */
    public static final String REFUSED_KEY = "message.voidcraft.match.block_guarded";

    private static volatile Rule rule;
    private static boolean registered;

    private MatchBlockGuard() {
    }

    /**
     * Installs the rule, or removes it with {@code null} when the server stops.
     *
     * @param newRule what a match holds, or null
     */
    public static synchronized void install(Rule newRule) {
        rule = newRule;
        if (registered) {
            return;
        }
        registered = true;
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            if (guarded(level, pos)) {
                tell(player);
                return false;
            }
            return true;
        });
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) ->
                guarded(level, pos) ? refuse(player) : InteractionResult.PASS);
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!placesBlock(player, hand)) {
                return InteractionResult.PASS;
            }
            BlockPos clicked = hit.getBlockPos();
            return guarded(level, clicked) || guarded(level, clicked.relative(hit.getDirection()))
                    ? refuse(player)
                    : InteractionResult.PASS;
        });
    }

    /**
     * Whether a rule guards a block. The one decision every callback makes, apart from the engine types it is given
     * in.
     *
     * @param rule the installed rule, or null
     * @param dimension the block's dimension
     * @param cell the block
     * @return true when a rule is installed and guards it
     */
    static boolean guards(Rule rule, DimensionKey dimension, BlockCell cell) {
        return rule != null && rule.guards(dimension, cell);
    }

    private static boolean guarded(Level level, BlockPos pos) {
        if (level.isClientSide() || !(level instanceof ServerLevel)) {
            return false;
        }
        ResourceLocation location = level.dimension().location();
        return guards(rule, new DimensionKey(location.getNamespace(), location.getPath()),
                new BlockCell(pos.getX(), pos.getY(), pos.getZ()));
    }

    /** Whether this use would place a block: what is in the hand doing the using is a block item. */
    private static boolean placesBlock(Player player, InteractionHand hand) {
        return player.getItemInHand(hand).getItem() instanceof BlockItem;
    }

    private static InteractionResult refuse(Player player) {
        tell(player);
        return InteractionResult.FAIL;
    }

    private static void tell(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.displayClientMessage(Component.translatable(REFUSED_KEY), true);
        }
    }
}
