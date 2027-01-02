package dev.voidcraft.adapter.fabric.client.seat;

import dev.voidcraft.adapter.fabric.client.fighter.FighterPilot;
import dev.voidcraft.adapter.fabric.client.seat.holo.SeatCanopyHud;
import dev.voidcraft.adapter.fabric.client.seat.holo.SeatHoloRenderer;
import dev.voidcraft.adapter.fabric.seat.SeatRegistrations;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.renderer.entity.NoopRenderer;

/**
 * The chair's client half (ADR-0129, ADR-0130, ADR-0131): the invisible seat, the seat channels, the seated controls,
 * the hologram rig and the canopy overlay.
 */
public final class SeatClientRegistrations {

    private SeatClientRegistrations() {
    }

    /** Registers everything, once, from the client entry point. */
    public static void registerAll() {
        EntityRendererRegistry.register(SeatRegistrations.seatEntityType(), NoopRenderer::new);
        SeatNetworking.registerAll();
        SeatInput.register();
        ClientTickEvents.END_CLIENT_TICK.register(SeatInput::tick);
        SeatHoloRenderer.registerAll();
        SeatCanopyHud.registerAll();
        FighterPilot.registerAll();
    }
}
