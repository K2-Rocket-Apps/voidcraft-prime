package dev.voidcraft.adapter.fabric.ownership;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * Refuses a block edit on an owned ship when the player does not have {@code MODIFY_HULL}. A ship with no owner is
 * not refused here. Match ships are still decided by {@code MatchBlockGuard}, which is asked as well.
 */
public final class OwnedHullGuard {

    /** The line a refused player sees above the hotbar. */
    public static final String REFUSED_KEY = "message.voidcraft.ownership.hull";

    /** Whether this player may not change this block. */
    @FunctionalInterface
    public interface Rule {
        /**
         * @param player the player
         * @param level the level
         * @param pos the block
         * @return true to refuse
         */
        boolean refuses(ServerPlayer player, ServerLevel level, BlockPos pos);
    }

    private static volatile Rule rule;
    private static volatile Cargo cargo;
    private static boolean registered;

    /** Whether this player may not open a container on an owned ship. */
    @FunctionalInterface
    public interface Cargo {
        /**
         * @param player the player
         * @param level the level
         * @param pos the container
         * @return true to refuse
         */
        boolean refuses(ServerPlayer player, ServerLevel level, BlockPos pos);
    }

    private OwnedHullGuard() {
    }

    /**
     * @param newRule the ownership rule, or null when the server stops
     */
    public static synchronized void install(Rule newRule) {
        rule = newRule;
        if (registered) {
            return;
        }
        registered = true;
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.register(
                (level, player, pos, state, blockEntity) -> {
                    if (refuses(player, level, pos)) {
                        tell(player);
                        return false;
                    }
                    return true;
                });
        net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.register(
                (player, level, hand, pos, direction) -> refuses(player, level, pos)
                        ? refuse(player) : net.minecraft.world.InteractionResult.PASS);
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            net.minecraft.world.item.Item held = player.getItemInHand(hand).getItem();
            if (held instanceof net.minecraft.world.item.FlintAndSteelItem
                    || held instanceof net.minecraft.world.item.FireChargeItem) {
                BlockPos clicked = hit.getBlockPos();
                if (refuses(player, world, clicked)
                        || refuses(player, world, clicked.relative(hit.getDirection()))) {
                    tell(player);
                    return net.minecraft.world.InteractionResult.FAIL;
                }
            }
            BlockPos pos = hit.getBlockPos();
            net.minecraft.world.level.block.Block block = world.getBlockState(pos).getBlock();
            boolean container = block instanceof net.minecraft.world.level.block.ChestBlock
                    || block instanceof net.minecraft.world.level.block.BarrelBlock
                    || block instanceof net.minecraft.world.level.block.ShulkerBoxBlock;
            if (container && refusesCargo(player, world, pos)) {
                tellCargo(player);
                return net.minecraft.world.InteractionResult.FAIL;
            }
            return net.minecraft.world.InteractionResult.PASS;
        });
    }

    /**
     * @param newCargo the cargo rule, or null when the server stops
     */
    public static void installCargo(Cargo newCargo) {
        cargo = newCargo;
    }

    private static net.minecraft.world.InteractionResult refuse(Player player) {
        tell(player);
        return net.minecraft.world.InteractionResult.FAIL;
    }

    /**
     * Whether placing this item would put any part of it on an owned hull the player may not edit: the cell itself,
     * a door's upper half, or a bed's other half.
     *
     * @param player the player
     * @param level the level
     * @param pos where the block would go
     * @param item the block item
     * @return true to refuse
     */
    public static boolean refusesPlacement(Player player, Level level, BlockPos pos,
            net.minecraft.world.item.Item item) {
        if (refuses(player, level, pos)) {
            return true;
        }
        if (item instanceof net.minecraft.world.item.DoubleHighBlockItem) {
            return refuses(player, level, pos.above());
        }
        if (item instanceof net.minecraft.world.item.BedItem) {
            for (net.minecraft.core.Direction side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                if (refuses(player, level, pos.relative(side))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @param player the player, or null for a dispenser
     * @param level the level
     * @param pos the block
     * @return true when the edit is refused
     */
    public static boolean refuses(Player player, Level level, BlockPos pos) {
        Rule current = rule;
        if (current == null || !(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel server)
                || level.isClientSide()) {
            return false;
        }
        return current.refuses(serverPlayer, server, pos);
    }

    private static boolean refusesCargo(Player player, Level level, BlockPos pos) {
        Cargo current = cargo;
        if (current == null || !(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel server)
                || level.isClientSide()) {
            return false;
        }
        return current.refuses(serverPlayer, server, pos);
    }

    private static void tellCargo(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.displayClientMessage(Component.translatable("message.voidcraft.ownership.cargo"), true);
        }
    }

    /**
     * @param player the player, or null
     */
    public static void tell(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.displayClientMessage(Component.translatable(REFUSED_KEY), true);
        }
    }
}
