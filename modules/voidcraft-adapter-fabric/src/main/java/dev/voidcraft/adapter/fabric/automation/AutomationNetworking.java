package dev.voidcraft.adapter.fabric.automation;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.adapter.fabric.bridge.AutomationConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.application.computer.LumenExplanations;
import dev.voidcraft.contract.automation.AutomationCodec;
import dev.voidcraft.contract.automation.AutomationConsoleView;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationFaultCode;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Automation Console's two channels (ADR-0147 D2).
 *
 * <p><b>{@code voidcraft:automation_edit}</b>, serverbound: one {@link AutomationEdit}. Read with a bounded length,
 * decoded on the network thread by the strict codec, rate-limited per player before anything is queued, and acted on
 * only on the server thread, and only for a player whose open menu is an Automation Console they are seated at: it
 * becomes an {@code automation.request_edit} station command under that player's own session, which the station
 * pipeline decides. The packet names no ship and no station.
 *
 * <p><b>{@code voidcraft:automation_view}</b>, clientbound: the {@link AutomationConsoleView} of the ship that
 * player's console is on, built on the server and sent only to that seat, at most once a second, or the tick after
 * one of their edits, and not again while nothing in it changed (at most every five seconds then). It is capped at
 * {@link AutomationCodec#MAX_VIEW_BYTES}, under ADR-0003's per-observer ceiling.
 */
public final class AutomationNetworking {

    /** Serverbound: one edit. */
    public static final ResourceLocation EDIT = new ResourceLocation("voidcraft", "automation_edit");
    /** Clientbound: one seat's view. */
    public static final ResourceLocation VIEW = new ResourceLocation("voidcraft", "automation_view");
    /** Edits one player may queue on the server thread in a second. */
    public static final int EDITS_PER_SECOND = 20;
    /** How often a seated player's view is refreshed. */
    public static final int VIEW_EVERY_TICKS = 20;
    /** How often an unchanged view is sent again anyway. */
    public static final int UNCHANGED_EVERY_TICKS = 100;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/automation");
    private static final Map<UUID, long[]> WINDOWS = new ConcurrentHashMap<>();
    private static final Map<UUID, Sent> SENT = new ConcurrentHashMap<>();

    private AutomationNetworking() {
    }

    /** Registers the receiver and the per-tick publisher; once. */
    public static void registerAll() {
        ServerPlayNetworking.registerGlobalReceiver(EDIT, (server, player, handler, buf, sender) -> {
            if (!admit(player.getUUID(), System.nanoTime())) {
                return;
            }
            byte[] bytes;
            try {
                bytes = buf.readByteArray(AutomationCodec.MAX_EDIT_BYTES);
            } catch (RuntimeException oversized) {
                LOG.debug("dropped an oversized automation edit from {}", player.getGameProfile().getName());
                return;
            }
            if (buf.isReadable()) {
                LOG.debug("dropped an automation edit with trailing bytes from {}", player.getGameProfile().getName());
                return;
            }
            AutomationEdit edit;
            try {
                edit = AutomationCodec.decodeEdit(bytes);
            } catch (IllegalArgumentException malformed) {
                LOG.debug("dropped a malformed automation edit from {}: {}", player.getGameProfile().getName(),
                        malformed.getMessage());
                return;
            }
            // Decoded on the network thread; acted on only on the server thread.
            server.execute(() -> handle(player, edit));
        });
        ProfileCallbacks.end(TickWork.AUTOMATION, AutomationNetworking::publish);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            WINDOWS.remove(handler.getPlayer().getUUID());
            SENT.remove(handler.getPlayer().getUUID());
        });
    }

    private static void handle(ServerPlayer player, AutomationEdit edit) {
        Optional<BridgeStationBlockEntity> console = consoleOf(player);
        if (console.isEmpty()) {
            return;
        }
        Optional<CommandAcknowledgement> ack = console.orElseThrow().submitAutomationEdit(player, edit);
        if (ack.isEmpty()) {
            player.displayClientMessage(Component.translatable("message.voidcraft.automation.not_seated"), true);
            return;
        }
        if (ack.orElseThrow().status() == CommandStatus.REJECTED) {
            player.displayClientMessage(Component.translatable("message.voidcraft.automation.refused",
                    LumenExplanations.of(ack.orElseThrow().reason().orElse(StationFaultCode.MALFORMED))), true);
        }
        // The edit drains next tick: the view after that shows it, or shows that it was not applied.
        SENT.compute(player.getUUID(), (id, sent) -> sent == null ? new Sent(0, 0L, true)
                : new Sent(sent.hash(), sent.tick(), true));
    }

    private static void publish(MinecraftServer server) {
        long tick = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Optional<BridgeStationBlockEntity> console = consoleOf(player);
            if (console.isEmpty()) {
                SENT.remove(player.getUUID());
                continue;
            }
            Sent sent = SENT.get(player.getUUID());
            boolean due = sent == null || sent.pending() || tick - sent.tick() >= VIEW_EVERY_TICKS;
            if (!due) {
                continue;
            }
            if (sent != null && sent.pending() && tick - sent.tick() < 2) {
                // Wait for the edit's drain, which runs at the start of the next tick.
                continue;
            }
            Optional<ShipKey> ship = console.orElseThrow().boundShip();
            var views = BridgeStationBridge.automationViews();
            if (ship.isEmpty() || views.isEmpty() || !ServerPlayNetworking.canSend(player, VIEW)) {
                continue;
            }
            byte[] bytes;
            try {
                bytes = AutomationCodec.encodeView(views.orElseThrow().apply(ship.orElseThrow()));
            } catch (RuntimeException failure) {
                LOG.warn("the automation view for {} could not be built: {}", player.getGameProfile().getName(),
                        failure.toString());
                SENT.put(player.getUUID(), new Sent(0, tick, false));
                continue;
            }
            int hash = Arrays.hashCode(bytes);
            if (sent != null && !sent.pending() && sent.hash() == hash
                    && tick - sent.tick() < UNCHANGED_EVERY_TICKS) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            buf.writeByteArray(bytes);
            ServerPlayNetworking.send(player, VIEW, buf);
            SENT.put(player.getUUID(), new Sent(hash, tick, false));
        }
    }

    private static Optional<BridgeStationBlockEntity> consoleOf(ServerPlayer player) {
        if (player.containerMenu instanceof AutomationConsoleMenu menu) {
            return menu.console();
        }
        return Optional.empty();
    }

    /** One-second fixed window per player, on the network thread. */
    static boolean admit(UUID player, long nowNanos) {
        long[] window = WINDOWS.computeIfAbsent(player, ignored -> new long[] {nowNanos, 0});
        synchronized (window) {
            if (nowNanos - window[0] >= 1_000_000_000L) {
                window[0] = nowNanos;
                window[1] = 0;
            }
            if (window[1] >= EDITS_PER_SECOND) {
                return false;
            }
            window[1]++;
            return true;
        }
    }

    private record Sent(int hash, long tick, boolean pending) {
    }
}
