package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.adapter.fabric.space.PlacedBlocks;
import java.util.Optional;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;

/**
 * Lets a player who may not build use a repair tool on a block (Issue #316, ADR-0143 D5).
 *
 * <p>Vanilla 1.20.1 never calls an item's {@code useOn} for a player without build rights unless the stack lists the
 * block in its {@code CanPlaceOn} tag, so in Adventure, the game mode a match holds every participant in (ADR-0120 D8),
 * a repair tool would do nothing at all. This callback offers that use to the repair gateway itself, and only where the
 * gateway has an open repair task under the click, so a console, a door or anything else right-clicked with a tool in
 * hand is decided as it always was. It decides nothing: the repair access port still judges the player, and refuses
 * anyone a match ship's crew rule or the operator rule refuses.
 */
public final class AdventureRepairUse {

    private static boolean registered;

    private AdventureRepairUse() {
    }

    /** Registers the callback, once per process. */
    public static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || hand != InteractionHand.MAIN_HAND
                    || !(player instanceof ServerPlayer server) || server.mayBuild() || server.isSpectator()) {
                return InteractionResult.PASS;
            }
            Optional<dev.voidcraft.model.repair.RepairToolId> tool = RepairToolItem.toolOf(
                    server.getMainHandItem());
            if (tool.isEmpty() || !RepairInteractionBridge.hasTaskAt(server,
                        PlacedBlocks.at(level, hit.getBlockPos()), hit.getDirection(),
                    tool.orElseThrow())) {
                return InteractionResult.PASS;
            }
            return RepairInteractionBridge.submit(server,
                        PlacedBlocks.at(level, hit.getBlockPos()), hit.getDirection(), tool.orElseThrow())
                    ? InteractionResult.CONSUME
                    : InteractionResult.PASS;
        });
    }
}
