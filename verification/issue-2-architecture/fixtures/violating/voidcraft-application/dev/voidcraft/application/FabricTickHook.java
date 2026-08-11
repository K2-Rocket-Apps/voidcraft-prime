// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: the tick driver binding itself to the platform.
package dev.voidcraft.application;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/** Illustrative orchestration class that registers its own platform hook. */
public final class FabricTickHook {

    public void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> { });
    }
}
