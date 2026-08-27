package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.model.repair.RepairToolId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;

/** Server-owned ingress for a physical repair-tool use. */
@FunctionalInterface
public interface RepairInteractionGateway {

    /** Queues an already-authenticated server player's actual block interaction. */
    boolean submit(ServerPlayer player, BlockPos clicked, Direction face, RepairToolId tool);
}
