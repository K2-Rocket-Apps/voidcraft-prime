package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.space.PlacedBlock;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;

/** Server-owned ingress for a physical repair-tool use. */
@FunctionalInterface
public interface RepairInteractionGateway {

    /** Queues an already-authenticated server player's actual block interaction. */
    boolean submit(ServerPlayer player, PlacedBlock clicked, Direction face, RepairToolId tool);

    /**
     * Whether a use of {@code tool} on this block would reach an open repair task now. A block with
     * a use of its own (a console) asks this first, so a repair tool in hand never stops it opening
     * when there is nothing on it to repair.
     */
    default boolean hasTaskAt(ServerPlayer player, PlacedBlock clicked, Direction face, RepairToolId tool) {
        return true;
    }
}
