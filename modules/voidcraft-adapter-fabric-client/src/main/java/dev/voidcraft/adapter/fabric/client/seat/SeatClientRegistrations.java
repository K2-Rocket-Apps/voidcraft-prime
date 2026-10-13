package dev.voidcraft.adapter.fabric.client.seat;

import dev.voidcraft.adapter.fabric.seat.SeatRegistrations;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.renderer.entity.NoopRenderer;

/** The chair's client half (ADR-0124, ADR-0125): the invisible seat, the seat channels and the seated controls. */
public final class SeatClientRegistrations {

    private SeatClientRegistrations() {
    }

    /** Registers everything, once, from the client entry point. */
    public static void registerAll() {
        EntityRendererRegistry.register(SeatRegistrations.seatEntityType(), NoopRenderer::new);
        SeatNetworking.registerAll();
        SeatInput.register();
        ClientTickEvents.END_CLIENT_TICK.register(SeatInput::tick);
    }
}
