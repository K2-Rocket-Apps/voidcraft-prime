package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.adapter.fabric.space.SkyProjectionPacket;
import dev.voidcraft.client.space.ReportOnce;
import dev.voidcraft.contract.space.SkyProjection;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Receives the sky this player is shown; it computes nothing the server did not send. */
public final class SkyProjectionClientNetworking {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space-sky");

    /** A sky this client cannot read is said once per connection, not once per packet. */
    private static final ReportOnce UNREADABLE = new ReportOnce();

    private SkyProjectionClientNetworking() {
    }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                SkyProjectionPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    SkyProjection sky;
                    try {
                        sky = SkyProjectionPacket.read(buf);
                    } catch (RuntimeException malformed) {
                        String reason = String.valueOf(malformed.getMessage());
                        client.execute(() -> SkyProjectionClientState.refused(reason));
                        // A review found this dropped every sky without a word, so a new client on an old
                        // server (or the reverse) saw stars only and had nothing to explain why.
                        if (UNREADABLE.first()) {
                            LOGGER.warn("The server sent a sky this client cannot read ({}). The mod versions "
                                    + "probably differ, so only this client's own stars are drawn. This is said "
                                    + "once per connection.", malformed.getMessage());
                        }
                        return;
                    }
                    client.execute(() -> SkyProjectionClientState.accept(sky));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> {
                    UNREADABLE.reset();
                    client.execute(SkyProjectionClientNetworking::forget);
                });
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(SkyProjectionClientNetworking::forget));
    }

    /** Forgets the sky and everything drawn from it: its glides, notices and textures (ADR-0126). */
    private static void forget() {
        SkyProjectionClientState.reset();
        CelestialPass.reset();
        SpaceTextures.release();
        TransitionFrame.release();
    }
}
