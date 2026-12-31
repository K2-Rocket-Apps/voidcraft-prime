package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngineeringConsoleMenu;
import dev.voidcraft.adapter.fabric.computer.ComputerViews;
import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * The Engineering console's power panel: a report every half second, and at once after a breaker or lock change, to
 * each player whose open menu is an Engineering console; and its presses, submitted from that console's own session.
 */
public final class PowerPanelNetwork {
    public static final ResourceLocation VIEW = new ResourceLocation("voidcraft", "power_panel_view");
    public static final ResourceLocation ORDER = new ResourceLocation("voidcraft", "power_panel_order");
    /** Ticks between reports when nothing changed. */
    public static final int PERIOD_TICKS = 10;

    private static final Set<ShipKey> CHANGED = new HashSet<>();
    private static final Map<UUID, Long> LAST_ORDER = new HashMap<>();
    private static Function<ShipKey, Optional<PowerPanelReport>> source = ship -> Optional.empty();

    private PowerPanelNetwork() {}

    /**
     * @param reports each ship's panel report
     */
    public static void install(Function<ShipKey, Optional<PowerPanelReport>> reports) {
        CHANGED.clear();
        LAST_ORDER.clear();
        source = Objects.requireNonNull(reports, "reports");
    }

    public static void clear() {
        install(ship -> Optional.empty());
    }

    /**
     * Sends the ship's panels a report in the next server tick, not at the next half second.
     *
     * @param ship a ship whose breakers or lock changed
     */
    public static void changed(ShipKey ship) {
        CHANGED.add(Objects.requireNonNull(ship, "ship"));
    }

    public static void register() {
        ProfileCallbacks.end(TickWork.POWER, PowerPanelNetwork::publish);
        ServerPlayNetworking.registerGlobalReceiver(ORDER, (server, player, handler, buf, sender) ->
                PowerPanelOrder.read(buf).ifPresent(order -> server.execute(() -> press(player, order))));
    }

    private static void publish(MinecraftServer server) {
        long tick = server.getTickCount();
        boolean periodic = tick % PERIOD_TICKS == 0;
        if (!periodic && CHANGED.isEmpty()) {
            return;
        }
        Map<ShipKey, Optional<PowerPanelReport>> reports = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.containerMenu instanceof EngineeringConsoleMenu menu)
                    || !ServerPlayNetworking.canSend(player, VIEW)) {
                continue;
            }
            Optional<ShipKey> ship = menu.console().flatMap(console -> console.attendedShip(player));
            if (ship.isEmpty() || !periodic && !CHANGED.contains(ship.get())) {
                continue;
            }
            Optional<PowerPanelReport> report = reports.computeIfAbsent(ship.get(), source);
            if (report.isEmpty()) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            PowerPanelCodec.write(buf, menu.containerId, report.get());
            ServerPlayNetworking.send(player, VIEW, buf);
        }
        CHANGED.clear();
        if (tick % 200 == 0) {
            Set<UUID> online = new HashSet<>();
            server.getPlayerList().getPlayers().forEach(player -> online.add(player.getUUID()));
            LAST_ORDER.keySet().retainAll(online);
        }
    }

    private static void press(ServerPlayer player, PowerPanelOrder order) {
        long tick = player.serverLevel().getServer().getTickCount();
        // One press a tick per player, as the Drones console allows.
        Long last = LAST_ORDER.put(player.getUUID(), tick);
        if (last != null && last == tick) {
            return;
        }
        boolean engineering = player.containerMenu instanceof EngineeringConsoleMenu;
        BridgeStationBlockEntity console = engineering
                ? ((EngineeringConsoleMenu) player.containerMenu).console().orElse(null) : null;
        Optional<ShipKey> attended = console == null ? Optional.empty() : console.attendedShip(player);
        order.plan(player.containerMenu.containerId, engineering, attended, number -> attended.flatMap(ship ->
                ComputerViews.fixture(ship, AutomationActionKind.BREAKER, number))
                .map(fixture -> new PowerPanelOrder.Numbered(fixture.cell(), new ComponentKey(fixture.component()))))
                .ifPresent(submit -> {
                    console.pressFromSeat(player, submit.kind(), submit.target(), submit.payload());
                    changed(attended.orElseThrow());
                });
    }
}
