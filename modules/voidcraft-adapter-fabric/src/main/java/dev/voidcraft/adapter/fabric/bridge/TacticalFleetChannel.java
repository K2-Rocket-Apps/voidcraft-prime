package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Action;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Member;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Seat;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.View;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Server-thread transport. The player, seat, ship, lease and receiving observer all come from the server. */
public final class TacticalFleetChannel {
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "tactical_fleet");
    private static final Set<UUID> QUEUED = ConcurrentHashMap.newKeySet();
    private static TacticalFleetChannel current;

    public interface Authority extends TacticalFleetLinks.Access {
        boolean commands(Seat seat, UUID player);

        String aboard(dev.voidcraft.model.ship.ShipKey ship);
    }

    private final Authority access;
    private final TacticalFleetLinks links = new TacticalFleetLinks();
    private final Map<Seat, View> published = new HashMap<>();
    private final Map<Seat, Long> next = new HashMap<>();
    private final Map<UUID, Long> throttle = new HashMap<>();

    private TacticalFleetChannel(Authority access) {
        this.access = access;
    }

    public static void install(Authority access) {
        current = new TacticalFleetChannel(access);
    }

    static String aboard(dev.voidcraft.model.ship.ShipKey ship) {
        return current == null ? "" : current.access.aboard(ship);
    }

    static void clear() {
        current = null;
        QUEUED.clear();
    }

    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(CHANNEL, (server, player, handler, buffer, sender) -> {
            if (buffer.readableBytes() != 25) {
                return;
            }
            int menu = buffer.readInt();
            int code = buffer.readUnsignedByte();
            long who = buffer.readLong();
            long target = buffer.readLong();
            int reply = buffer.readInt();
            if (code == 0 || code >= Action.values().length || who < 0 || target < 0
                    || !QUEUED.add(player.getUUID())) {
                return;
            }
            server.execute(() -> {
                try {
                    if (current != null && player.containerMenu instanceof TacticalConsoleMenu held
                            && held.containerId == menu && held.stillValid(player)) {
                        current.press(server, player, held, Action.values()[code], who, target, reply);
                    }
                } finally {
                    QUEUED.remove(player.getUUID());
                }
            });
        });
    }

    private Map<Seat, ServerPlayer> occupied(MinecraftServer server) {
        var seats = new HashMap<Seat, ServerPlayer>();
        for (var player : server.getPlayerList().getPlayers()) {
            if (player.containerMenu instanceof TacticalConsoleMenu held && !player.isRemoved() && player.isAlive()) {
                held.console().filter(console -> console.role().equals(StationRoles.TACTICAL))
                        .flatMap(console -> console.attendedShip(player)
                                .flatMap(ship -> console.sessionOf(player).map(session -> new Seat(ship, session))))
                        .filter(seat -> access.commands(seat, player.getUUID()))
                        .ifPresent(seat -> seats.put(seat, player));
            }
        }
        return seats;
    }

    private void press(MinecraftServer server, ServerPlayer player, TacticalConsoleMenu menu,
            Action action, long who, long target, int id) {
        long now = server.getTickCount();
        if (now < throttle.getOrDefault(player.getUUID(), 0L)) {
            return;
        }
        throttle.put(player.getUUID(), now + 4);
        var seats = occupied(server);
        seats.forEach((seat, owner) -> {
            if (player == owner) {
                long token = links.press(access, new ArrayList<>(seats.keySet()), seat, action, who, target, id, now);
                if (token > 0) {
                    menu.console().ifPresent(console -> console.submitSet(player, token, null));
                }
            }
        });
    }

    /** Changed rows only. Reserve a tick like a sensor packet so normal bridge payloads never stack on it. */
    public static Set<Long> publish(MinecraftServer server, Set<Long> busy) {
        if (current == null) {
            return busy;
        }
        return current.send(server, busy);
    }

    private Set<Long> send(MinecraftServer server, Set<Long> busy) {
        long now = server.getTickCount();
        if (now % 100 == 0) {
            throttle.values().removeIf(tick -> tick <= now);
        }
        if (links.empty() && published.isEmpty()) {
            return busy;
        }
        var seats = occupied(server);
        links.refresh(access, new ArrayList<>(seats.keySet()), now);
        published.keySet().retainAll(seats.keySet());
        next.keySet().retainAll(seats.keySet());
        Set<Long> reserved = new HashSet<>(busy);
        seats.forEach((seat, player) -> {
            long actor = ActorKeys.fromUuid(player.getUUID()).value();
            if (busy.contains(actor) || now < next.getOrDefault(seat, 0L)) {
                return;
            }
            View view = links.view(access, seat);
            if (view.equals(published.getOrDefault(seat, View.EMPTY))
                    && (view.equals(View.EMPTY) || now < next.getOrDefault(seat, 0L) + 60)
                    || !ServerPlayNetworking.canSend(player, CHANNEL)) {
                return;
            }
            FriendlyByteBuf packet = PacketByteBufs.create();
            packet.writeInt(player.containerMenu.containerId);
            write(packet, view);
            ServerPlayNetworking.send(player, CHANNEL, packet);
            reserved.add(actor);
            next.put(seat, now + 20);
            if (view.equals(View.EMPTY)) {
                published.remove(seat);
            } else {
                published.put(seat, view);
            }
        });
        return reserved;
    }

    static void write(FriendlyByteBuf buf, View view) {
        buf.writeBoolean(view.leading());
        buf.writeByte(view.pending().ordinal());
        buf.writeInt(view.reply());
        buf.writeLong(view.sender());
        buf.writeLong(view.focus());
        buf.writeByte(view.members().size());
        for (var member : view.members()) {
            buf.writeLong(member.contact());
            buf.writeLong(member.target());
            buf.writeByte(member.order().ordinal());
        }
    }

    public static View read(FriendlyByteBuf buf) {
        boolean leader = buf.readBoolean();
        Action pending = action(buf);
        int reply = buf.readInt();
        long sender = buf.readLong();
        long focus = buf.readLong();
        int count = buf.readUnsignedByte();
        if (count > TacticalFleetLinks.LIMIT || buf.readableBytes() != count * 17) {
            throw new IllegalArgumentException("fleet size");
        }
        var members = new ArrayList<Member>();
        for (int i = 0; i < count; i++) {
            members.add(new Member(buf.readLong(), buf.readLong(), action(buf)));
        }
        return new View(leader, members, pending, reply, sender, focus);
    }

    private static Action action(FriendlyByteBuf buf) {
        int code = buf.readUnsignedByte();
        if (code >= Action.values().length) {
            throw new IllegalArgumentException("fleet order");
        }
        return Action.values()[code];
    }
}
