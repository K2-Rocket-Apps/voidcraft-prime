package dev.voidcraft.adapter.fabric.client.tractor;

import dev.voidcraft.adapter.fabric.tractor.TractorEmitterStatePacket;
import dev.voidcraft.adapter.fabric.tractor.TractorGroupEventPacket;
import dev.voidcraft.client.tractor.TractorEmitterStates;
import dev.voidcraft.client.tractor.TractorGroupCueLog;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * The client's one live store of tractor emitter states and group events (tractor v2), and the receivers that
 * fill them. Everything the picture draws an emitter or cuts a shot from is read here:
 *
 * <ul>
 *   <li>{@link #emitters()}: by ship id and cell, each emitter's phase, progress, mode, group, flags, strain and
 *       heat ({@code TractorEmitterStates.View}); a block entity renderer asks with its ship's id and its own
 *       block position;
 *   <li>{@link #cues()}: the newest group events and a listener list ({@code TractorGroupCueLog}).
 * </ul>
 *
 * <p>The clock is {@link TractorBeamClientState#tick()}, the same one the beams age by, so an emitter and its
 * beam count time together, slow motion included. Client-thread confined: the receivers hand over with
 * {@code execute}.
 */
public final class TractorEmitterClientState {

    private static final TractorEmitterStates EMITTERS = new TractorEmitterStates();
    private static final TractorGroupCueLog CUES = new TractorGroupCueLog();

    private TractorEmitterClientState() {
    }

    /** @return the emitter store */
    public static TractorEmitterStates emitters() {
        return EMITTERS;
    }

    /** @return the group event log */
    public static TractorGroupCueLog cues() {
        return CUES;
    }

    /** @return the clock both stores are stamped with: {@link TractorBeamClientState#tick()} */
    public static long tick() {
        return TractorBeamClientState.tick();
    }

    /** Registers both receivers and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(TractorEmitterStatePacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    TractorEmitterStatePacket.Payload payload = TractorEmitterStatePacket.read(buf);
                    client.execute(() -> EMITTERS.accept(payload.sourceId(), payload.emitters(), tick()));
                });
        ClientPlayNetworking.registerGlobalReceiver(TractorGroupEventPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    Optional<dev.voidcraft.model.tractor.TractorGroupCue> cue = TractorGroupEventPacket.read(buf);
                    cue.ifPresent(heard -> client.execute(() -> CUES.accept(heard, tick())));
                });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> {
            EMITTERS.reset();
            CUES.reset();
        }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            EMITTERS.reset();
            CUES.reset();
        }));
    }

    /** Forgets ships the server stopped refreshing. Called once a client tick, after the beam clock advances. */
    public static void advanceTick() {
        EMITTERS.expire(tick());
    }
}
