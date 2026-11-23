package dev.voidcraft.adapter.fabric.client.drone;

import dev.voidcraft.adapter.fabric.drone.RepairDroneRegistrations;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;

/** Registers the repair drone feature's client renderers (ADR-0173): Stage 2's GeckoLib PoC stand. */
public final class RepairDroneClientRegistrations {

    private RepairDroneClientRegistrations() {
    }

    /** Registers the PoC stand's GeckoLib renderer, once. */
    public static void registerAll() {
        BlockEntityRendererRegistry.register(RepairDroneRegistrations.pocBlockEntityType(),
                context -> new RepairDronePocRenderer());
    }
}
