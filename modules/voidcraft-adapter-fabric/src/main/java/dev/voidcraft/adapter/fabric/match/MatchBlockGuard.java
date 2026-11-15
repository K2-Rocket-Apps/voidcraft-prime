package dev.voidcraft.adapter.fabric.match;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BedItem;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.FireChargeItem;
import net.minecraft.world.item.FlintAndSteelItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

/**
 * Nobody breaks or places a block on a match ship or in a match's arena (Issue #314, ADR-0120 D8, ADR-0123 D5).
 *
 * <p>Adventure already keeps a participant's hands off blocks (ADR-0122 D5). This is the guard that does not depend on
 * a game mode: it covers every player, a participant or not, Survival or Creative, so a bystander cannot dig into a
 * match ship or build in its arena either. It refuses, where its {@link Rule} says:
 *
 * <ul>
 *   <li>breaking a block ({@code PlayerBlockBreakEvents.BEFORE}, {@code AttackBlockCallback});
 *   <li>placing a block from any block item, judged where the block would actually go, after scaffolding and the
 *       like have moved it, and including a door's upper half and a bed's head ({@code BlockItemPlaceMixin});
 *   <li>pouring a fluid from a bucket, by a player or a dispenser ({@code BucketItemEmptyMixin});
 *   <li>lighting a fire with flint and steel or a fire charge ({@code UseBlockCallback});
 *   <li>an explosion's breaking of the arena's world blocks ({@link #spare}, from the explosion mixin). A match
 *       ship's own blocks are already judged by damage protection, which refuses anything from outside the match.
 * </ul>
 *
 * <p>It refuses only these. Right-clicking a console, a door or a repair tool on a block is none of them, so the
 * station pipeline and the repair gate still decide those, as the ADR allows, whatever the player holds. Not guarded,
 * and named rather than hidden: a piston outside the arena pushing into it, and fire or fluid spreading into it from
 * outside.
 *
 * <p>With no rule installed, or a rule that holds nothing (no match), every check passes at once. Global Fabric
 * callbacks and mixins, registered once per process; server thread only.
 */
public final class MatchBlockGuard {

    /** Which world blocks a match holds right now. */
    public interface Rule {

        /**
         * @param dimension the block's dimension
         * @param cell the block
         * @return true when no player may break it or place a block into it
         */
        boolean guards(DimensionKey dimension, BlockCell cell);

        /** @return whether a match holds anything at all: false lets every check pass without asking per block */
        default boolean holding() {
            return true;
        }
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
            Item held = player.getItemInHand(hand).getItem();
            if (!(held instanceof FlintAndSteelItem) && !(held instanceof FireChargeItem)) {
                return InteractionResult.PASS;
            }
            BlockPos clicked = hit.getBlockPos();
            return guarded(level, clicked) || guarded(level, clicked.relative(hit.getDirection()))
                    ? refuse(player)
                    : InteractionResult.PASS;
        });
    }

    /**
     * Whether a rule guards a block. The one decision every callback and mixin makes, apart from the engine types it
     * is given in.
     *
     * @param rule the installed rule, or null
     * @param dimension the block's dimension
     * @param cell the block
     * @return true when a rule is installed, holds something, and guards it
     */
    static boolean guards(Rule rule, DimensionKey dimension, BlockCell cell) {
        return rule != null && rule.holding() && rule.guards(dimension, cell);
    }

    /**
     * Whether placing a block item's block at a position would put any part of it on guarded ground: the position
     * itself, a double-high block's upper half, or (a bed's head going any way) a horizontal neighbour.
     *
     * @param level the level
     * @param pos where the block goes, after the item has adjusted it
     * @param item the block item
     * @return true to refuse the placement
     */
    public static boolean refusesPlacement(Level level, BlockPos pos, Item item) {
        if (guarded(level, pos)) {
            return true;
        }
        if (item instanceof DoubleHighBlockItem) {
            return guarded(level, pos.above());
        }
        if (item instanceof BedItem) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (guarded(level, pos.relative(side))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a block may not be changed by a player's hand: the bucket mixin's question.
     *
     * @param level the level
     * @param pos the block
     * @return true when a match holds it
     */
    public static boolean guarded(Level level, BlockPos pos) {
        Rule current = rule;
        if (current == null || !current.holding() || level.isClientSide() || !(level instanceof ServerLevel)) {
            return false;
        }
        ResourceLocation location = level.dimension().location();
        return guards(current, new DimensionKey(location.getNamespace(), location.getPath()),
                new BlockCell(pos.getX(), pos.getY(), pos.getZ()));
    }

    /**
     * Takes every guarded block out of an explosion's list before it breaks them, so the arena survives a blast set
     * off outside it. Free while no match holds anything.
     *
     * @param level the level
     * @param toBlow the explosion's mutable list of blocks to break
     */
    public static void spare(Level level, List<BlockPos> toBlow) {
        Rule current = rule;
        if (current == null || !current.holding() || toBlow.isEmpty()) {
            return;
        }
        toBlow.removeIf(pos -> guarded(level, pos));
    }

    private static InteractionResult refuse(Player player) {
        tell(player);
        return InteractionResult.FAIL;
    }

    /**
     * Tells a player, above the hotbar, why the block did not change.
     *
     * @param player the player, or null for a dispenser
     */
    public static void tell(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.displayClientMessage(Component.translatable(REFUSED_KEY), true);
        }
    }
}
