package dev.voidcraft.adapter.vs.client;

import java.util.Locale;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.joml.Vector3dc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * TEMPORARY evidence harness for Issue #39's planet transition rig, copied in by
 * {@code scripts/planet-transition-smoke.py} and removed afterwards; never part of the mod. Every ten client ticks
 * it logs the player's dimension and position, the screen in front of her, and every ship this client's Valkyrien
 * Skies ship world holds, with the dimension it is in and its world position, so the judge can decide from the
 * client's own state that it held the ship exactly once, in the right dimension, before and after each crossing.
 */
public final class PlanetClientWitness {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/planet-witness");
    private static long ticks;
    private static final java.util.concurrent.atomic.AtomicLong RECEIVED = new java.util.concurrent.atomic.AtomicLong();
    private static Object counted;

    /** Raw bytes off the socket (compressed, as sent), counted at the head of this connection's pipeline once. */
    private static void count(Minecraft client) {
        if (client.getConnection() == null) { return; }
        Object connection = client.getConnection().getConnection();
        if (connection == counted) { return; }
        try {
            for (java.lang.reflect.Field field : connection.getClass().getDeclaredFields()) {
                if (io.netty.channel.Channel.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    io.netty.channel.Channel channel = (io.netty.channel.Channel) field.get(connection);
                    if (channel == null) { return; }
                    channel.pipeline().addFirst("planet-witness-bytes", new io.netty.channel.ChannelInboundHandlerAdapter() {
                        @Override public void channelRead(io.netty.channel.ChannelHandlerContext context, Object message) {
                            if (message instanceof io.netty.buffer.ByteBuf buffer) { RECEIVED.addAndGet(buffer.readableBytes()); }
                            context.fireChannelRead(message);
                        }
                    });
                    counted = connection;
                    return;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException failed) {
            LOGGER.info("PLANETCLIENT byte counter unavailable: {}", failed.toString());
            counted = connection;
        }
    }

    private PlanetClientWitness() {
    }

    public static void register() {
        LOGGER.info("PLANETCLIENT harness installed");
        ClientTickEvents.END_CLIENT_TICK.register(PlanetClientWitness::tick);
    }

    private static void tick(Minecraft client) {
        count(client);
        if (++ticks % 10 != 0) {
            return;
        }
        String screen = client.screen == null ? "none" : client.screen.getClass().getSimpleName();
        if (client.player == null || client.level == null) {
            LOGGER.info("PLANETCLIENT t={} player=- dim=- screen={}", ticks, screen);
            return;
        }
        ClientShipWorld world = ValkyrienSkies.api().getClientShipWorld(client);
        TreeMap<Long, String> held = new TreeMap<>();
        if (world != null) {
            for (ClientShip ship : world.getAllShips()) {
                Vector3dc at = ship.getRenderTransform().getPositionInWorld();
                held.merge(ship.getId(), String.format(Locale.ROOT, "%s@%.1f,%.1f,%.1f", ship.getChunkClaimDimension(),
                        at.x(), at.y(), at.z()), (a, b) -> a + "|DUP|" + b);
            }
        }
        LOGGER.info("PLANETCLIENT t={} rx={} player={} dim={} pos={},{},{} screen={} held={}", ticks, RECEIVED.get(),
                client.player.getGameProfile().getName(), client.level.dimension().location(),
                String.format(Locale.ROOT, "%.1f", client.player.getX()),
                String.format(Locale.ROOT, "%.1f", client.player.getY()),
                String.format(Locale.ROOT, "%.1f", client.player.getZ()), screen, held);
    }
}
