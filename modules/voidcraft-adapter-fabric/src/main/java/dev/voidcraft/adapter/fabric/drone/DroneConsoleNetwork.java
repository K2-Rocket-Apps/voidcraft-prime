package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.SessionKey;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Only the two open, attended crew menus receive the fleet's inventory and orders. */
public final class DroneConsoleNetwork {
    public static final ResourceLocation VIEW = new ResourceLocation("voidcraft", "drone_console_view_v2");
    public static final ResourceLocation ORDER = new ResourceLocation("voidcraft", "drone_console_order");
    public static final ResourceLocation DETAIL = new ResourceLocation("voidcraft", "drone_console_detail");
    private static final Map<SessionKey, Pending> PENDING = new HashMap<>();
    private static final DroneConsoleDetail.Inbox DETAILS = new DroneConsoleDetail.Inbox();
    private static Function<ShipKey, Optional<DroneConsoleReport>> source = ship -> Optional.empty();

    private record Pending(long sequence, DroneConsoleSeat.State seat, long tick, DroneConsoleAction action) {}

    private DroneConsoleNetwork() {}

    public static void install(Function<ShipKey, Optional<DroneConsoleReport>> reports) {
        PENDING.clear();
        DETAILS.clear();
        source = reports;
    }

    /**
     * The report a Drones console on this ship would be sent now, for the ship computer's drone tools.
     *
     * @param ship the ship
     * @return her drone report, when she has a fleet
     */
    public static Optional<DroneConsoleReport> report(ShipKey ship) {
        return source.apply(ship);
    }

    public static void clear() {
        install(ship -> Optional.empty());
    }

    public static void register() {
        ProfileCallbacks.end(TickWork.DRONE_NETWORK, DroneConsoleNetwork::publish);
        ServerPlayNetworking.registerGlobalReceiver(ORDER, (server, player, handler, buf, sender) -> {
            if (buf.readableBytes() != 22) {
                return;
            }
            int menu = buf.readInt();
            long ship = buf.readLong();
            int action = buf.readUnsignedByte();
            int slot = buf.readUnsignedByte();
            long argument = buf.readLong();
            if (action < DroneConsoleAction.values().length) {
                server.execute(() -> press(player, menu, ship, DroneConsoleAction.values()[action], slot, argument));
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(DETAIL, (server, player, handler, buf, sender) -> {
            if (buf.readableBytes() != 13) {
                return;
            }
            int menu = buf.readInt();
            long ship = buf.readLong();
            int slot = buf.readByte();
            if (menu >= 0 && (slot == -1 || slot >= 1 && slot < DroneId.SLOTS)) {
                DETAILS.offer(player.getUUID(), new DroneConsoleDetail.Request(menu, ship, slot));
            }
        });
    }

    private static void publish(MinecraftServer server) {
        long tick = server.getTickCount();
        updateDetails(server, tick);
        PENDING.values().removeIf(pending -> {
            if (tick - pending.tick() <= 40) {
                return false;
            }
            pending.seat().feedback = "station.no_result";
            return true;
        });
        if (tick % 10 != 0) {
            return;
        }
        Map<ShipKey, Optional<DroneConsoleReport>> reports = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.containerMenu instanceof DroneConsoleSeat menu)
                    || !ServerPlayNetworking.canSend(player, VIEW)) {
                continue;
            }
            DroneConsoleSeat.State state = menu.drones();
            var ship = menu.console().flatMap(c -> c.attendedShip(player));
            if (state.selectedNavigationSlot >= 0 && (tick - state.lastDetailRequest
                    > DroneConsoleDetail.SUBSCRIPTION_TICKS
                    || ship.filter(key -> key.value() == state.selectedNavigationShip).isEmpty())) {
                state.selectedNavigationSlot = -1;
            }
            Optional<DroneConsoleReport> current = ship.flatMap(key -> reports.computeIfAbsent(key, source))
                    .map(report -> DroneConsoleDetail.project(report, state.selectedNavigationSlot));
            if (current.equals(state.report) && state.initialized && state.feedback.equals(state.sentFeedback)
                    && tick - state.lastPublished < 100) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            buf.writeVarInt(player.containerMenu.containerId);
            buf.writeOptional(current, DroneConsoleWire::write);
            buf.writeUtf(state.feedback, 96);
            ServerPlayNetworking.send(player, VIEW, buf);
            state.initialized = true;
            state.report = current;
            state.sentFeedback = state.feedback;
            state.lastPublished = tick;
        }
    }

    private static void updateDetails(MinecraftServer server, long tick) {
        if (DETAILS.size() == 0) {
            return;
        }
        if (tick % 20 == 0) {
            var connected = new java.util.HashSet<java.util.UUID>();
            server.getPlayerList().getPlayers().forEach(player -> connected.add(player.getUUID()));
            DETAILS.retain(connected);
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            var request = DETAILS.peek(player.getUUID());
            if (request == null) {
                continue;
            }
            if (!(player.containerMenu instanceof DroneConsoleSeat menu)) {
                DETAILS.take(player.getUUID());
                continue;
            }
            DroneConsoleSeat.State state = menu.drones();
            request = DETAILS.takeDue(player.getUUID(), state.lastDetailRequest, tick);
            if (request == null || player.containerMenu.containerId != request.menu()) {
                continue;
            }
            state.lastDetailRequest = tick;
            long expectedShip = request.ship();
            var attended = menu.console().flatMap(console -> console.attendedShip(player))
                    .filter(ship -> ship.value() == expectedShip);
            if (!DroneConsoleDetail.permitted(request, player.containerMenu.containerId, attended)) {
                state.selectedNavigationSlot = -1;
                continue;
            }
            var ship = attended.orElseThrow();
            int requestedSlot = request.slot();
            int slot = requestedSlot;
            if (requestedSlot >= 0) {
                var report = state.report.filter(value -> value.ship().equals(ship)).or(() -> source.apply(ship));
                if (report.stream().flatMap(value -> value.units().stream())
                        .noneMatch(unit -> unit.drone().id().slot() == requestedSlot)) {
                    slot = -1;
                }
            }
            if (state.selectedNavigationSlot != slot || state.selectedNavigationShip != expectedShip) {
                state.initialized = false;
            }
            state.selectedNavigationSlot = slot;
            state.selectedNavigationShip = expectedShip;
        }
    }

    private static void press(ServerPlayer player, int id, long expectedShip, DroneConsoleAction action, int slot,
            long argument) {
        if (!(player.containerMenu instanceof DroneConsoleSeat menu) || player.containerMenu.containerId != id
                || (player.containerMenu instanceof CaptainConsoleMenu)
                != (action == DroneConsoleAction.EMERGENCY_RECALL)) {
            return;
        }
        DroneConsoleSeat.State state = menu.drones();
        long tick = player.serverLevel().getServer().getTickCount();
        if (state.lastRequest == tick) {
            return;
        }
        state.lastRequest = tick;
        BridgeStationBlockEntity console = menu.console().orElse(null);
        if (console == null || console.attendedShip(player).filter(s -> s.value() == expectedShip).isEmpty()) {
            state.feedback = "station.no_seat";
            return;
        }
        // The seat may have recovered its physical context since the last half-second menu update.
        var ship = new ShipKey(expectedShip);
        var current = state.report.filter(r -> r.ship().equals(ship)).or(() -> source.apply(ship));
        var order = current.flatMap(report -> action.order(report, slot, argument));
        if (order.isEmpty()) {
            state.feedback = "fault.invalid_settings";
            return;
        }
        var ack = console.submitFromSeat(player, action.kind, new CommandPayload.DronePayload(order.orElseThrow()));
        if (ack.isEmpty()) {
            state.feedback = "station.no_seat";
        } else if (ack.get().status() == CommandStatus.REJECTED) {
            state.feedback = "station." + ack.get().reason().orElseThrow().name().toLowerCase(java.util.Locale.ROOT);
        } else {
            state.feedback = "queued." + action.name();
            PENDING.put(ack.get().session(), new Pending(ack.get().sequence(), state, tick, action));
        }
    }

    public static void resolved(SessionKey session, long sequence, Optional<DroneFaultCode> refusal) {
        Pending pending = PENDING.get(session);
        if (pending != null && pending.sequence() == sequence) {
            PENDING.remove(session);
            pending.seat().feedback = refusal.map(code -> "fault." + code.name().toLowerCase(java.util.Locale.ROOT))
                    .orElse("accepted." + pending.action().name());
        }
    }
}
