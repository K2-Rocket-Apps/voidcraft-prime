package dev.voidcraft.adapter.fabric.client.drone;

import dev.voidcraft.adapter.fabric.drone.DroneBayControllerBlock;
import dev.voidcraft.adapter.fabric.drone.RepairDroneEntity;
import dev.voidcraft.adapter.fabric.drone.RepairDroneRegistrations;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;

/** Installs the fleet, installed bay, and development stand renderers. */
public final class RepairDroneClientRegistrations {

    private RepairDroneClientRegistrations() {
    }

    /** Registers the GeckoLib renderers once at client startup. */
    public static void registerAll() {
        EntityRendererRegistry.register(RepairDroneEntity.type, RepairDroneRenderer::new);
        BlockEntityRendererRegistry.register(DroneBayControllerBlock.type, context -> new DroneBayRenderer());
        BlockEntityRendererRegistry.register(RepairDroneRegistrations.pocBlockEntityType(),
                context -> new RepairDronePocRenderer());
    }
}
