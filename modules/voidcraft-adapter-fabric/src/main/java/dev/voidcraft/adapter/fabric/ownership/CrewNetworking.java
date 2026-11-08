package dev.voidcraft.adapter.fabric.ownership;

import dev.voidcraft.application.ownership.CrewCommandPort;
import dev.voidcraft.application.ownership.CrewDesk;
import dev.voidcraft.application.ownership.CrewInviteView;
import dev.voidcraft.application.ownership.CrewTransferOffer;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Captain's crew page and the invitation inbox. Every press is a {@link CrewCommandPort} call. The packet never
 * names a ship, and a refused call writes nothing because the book does not.
 */
public final class CrewNetworking {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/ownership");
    private static final long MIN_GAP_NANOS = 200_000_000L;
    private static final Map<UUID, Long> LAST = new ConcurrentHashMap<>();

    private CrewNetworking() {
    }

    /**
     * @param ports the world's crew commands, null until a world is open
     */
    public static void register(Supplier<CrewCommandPort> ports) {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> server.execute(() -> {
            CrewCommandPort port = ports.get();
            if (port == null) {
                return;
            }
            ServerPlayer player = handler.getPlayer();
            List<CrewInviteView> inbox = port.inbox(player.getUUID());
            List<CrewTransferOffer> transfers = port.transfers(player.getUUID());
            if (inbox.isEmpty() && transfers.isEmpty()) {
                return;
            }
            sendInbox(player, inbox, transfers);
            if (!inbox.isEmpty() && !transfers.isEmpty()) {
                String word = inbox.size() == 1 ? " crew invitation" : " crew invitations";
                notice(player, "You have " + inbox.size() + word + " and a ship ownership offer waiting.");
            } else if (!inbox.isEmpty()) {
                String word = inbox.size() == 1 ? " crew invitation." : " crew invitations.";
                notice(player, "You have " + inbox.size() + word);
            } else if (!transfers.isEmpty()) {
                notice(player, "You have a ship ownership offer waiting.");
            }
        }));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> LAST.remove(handler.getPlayer().getUUID()));
        ServerPlayNetworking.registerGlobalReceiver(CrewChannels.QUERY, (server, player, handler, buf, sender) -> {
            int kind;
            try {
                kind = buf.readByte();
            } catch (RuntimeException malformed) {
                return;
            }
            server.execute(() -> answer(ports.get(), player, kind));
        });
        ServerPlayNetworking.registerGlobalReceiver(CrewChannels.ACTION, (server, player, handler, buf, sender) -> {
            int verb;
            String name;
            String role;
            long id;
            try {
                verb = buf.readByte();
                name = buf.readUtf(CrewChannels.MAX_NAME);
                role = buf.readUtf(CrewChannels.MAX_ROLE);
                id = buf.readLong();
            } catch (RuntimeException malformed) {
                return;
            }
            server.execute(() -> act(ports.get(), player, verb, name, role, id));
        });
    }

    private static void answer(CrewCommandPort port, ServerPlayer player, int kind) {
        if (port == null) {
            return;
        }
        if (kind == CrewChannels.INBOX) {
            sendInbox(player, port.inbox(player.getUUID()), port.transfers(player.getUUID()));
        } else if (kind == CrewChannels.DESK) {
            sendDesk(player, port.desk(player.getUUID()));
        }
    }

    private static void act(CrewCommandPort port, ServerPlayer player, int verb, String name, String role, long id) {
        if (port == null) {
            return;
        }
        long now = System.nanoTime();
        Long previous = LAST.get(player.getUUID());
        if (previous != null && now - previous < MIN_GAP_NANOS) {
            reply(player, "Too many crew actions.");
            return;
        }
        LAST.put(player.getUUID(), now);
        UUID actor = player.getUUID();
        String message = switch (verb) {
            case CrewChannels.INVITE -> port.invite(actor, name, role);
            case CrewChannels.CANCEL -> port.cancel(actor, name);
            case CrewChannels.REMOVE -> port.remove(actor, name);
            case CrewChannels.ROLE -> port.role(actor, name, role);
            case CrewChannels.LEAVE -> port.leave(actor);
            case CrewChannels.TRANSFER -> port.transfer(actor, name);
            case CrewChannels.TRANSFER_ACCEPT -> port.transferAccept(actor, name);
            case CrewChannels.TRANSFER_DECLINE -> port.transferDecline(actor, name);
            case CrewChannels.ACCEPT -> port.accept(actor, id);
            case CrewChannels.DECLINE -> port.decline(actor, id);
            case CrewChannels.POLICY -> port.policy(actor, name, "on".equals(role));
            default -> "That crew action is not one of this ship's.";
        };
        LOG.info("gui {} {} : {}", player.getGameProfile().getName(), verbName(verb), message);
        reply(player, message);
        if (verb == CrewChannels.ACCEPT || verb == CrewChannels.DECLINE || verb == CrewChannels.TRANSFER_ACCEPT
                || verb == CrewChannels.TRANSFER_DECLINE) {
            sendInbox(player, port.inbox(actor), port.transfers(actor));
        } else {
            sendDesk(player, port.desk(actor));
        }
        if (verb == CrewChannels.INVITE && message.startsWith("Invited ")) {
            ServerPlayer invitee = player.server.getPlayerList().getPlayerByName(name);
            if (invitee != null) {
                sendInbox(invitee, port.inbox(invitee.getUUID()), port.transfers(invitee.getUUID()));
                notice(invitee, player.getGameProfile().getName() + " invited you as "
                        + (role.isEmpty() ? "crew" : role) + ".");
            }
        }
        if (verb == CrewChannels.TRANSFER && message.startsWith("Offered ownership")) {
            ServerPlayer recipient = player.server.getPlayerList().getPlayerByName(name);
            if (recipient != null) {
                sendInbox(recipient, port.inbox(recipient.getUUID()), port.transfers(recipient.getUUID()));
                notice(recipient, player.getGameProfile().getName() + " offered you ownership of their ship.");
            }
        }
    }

    private static void reply(ServerPlayer player, String message) {
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        buf.writeByte(CrewChannels.REPLY);
        buf.writeUtf(clip(message), CrewChannels.MAX_TEXT);
        ServerPlayNetworking.send(player, CrewChannels.SNAPSHOT, buf);
    }

    private static void sendDesk(ServerPlayer player, CrewDesk desk) {
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        buf.writeByte(CrewChannels.DESK);
        buf.writeUtf(clip(desk.roster()), CrewChannels.MAX_TEXT);
        buf.writeBoolean(desk.crewHelm());
        buf.writeBoolean(desk.crewHull());
        buf.writeBoolean(desk.captainGrantsOfficer());
        ServerPlayNetworking.send(player, CrewChannels.SNAPSHOT, buf);
    }

    private static void sendInbox(ServerPlayer player, List<CrewInviteView> inbox,
            List<CrewTransferOffer> transfers) {
        List<CrewInviteView> shown = inbox.size() > CrewChannels.MAX_INVITES
                ? inbox.subList(0, CrewChannels.MAX_INVITES) : inbox;
        List<CrewTransferOffer> offered = transfers.size() > CrewChannels.MAX_INVITES
                ? transfers.subList(0, CrewChannels.MAX_INVITES) : transfers;
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        buf.writeByte(CrewChannels.INBOX);
        buf.writeVarInt(shown.size());
        for (CrewInviteView invite : shown) {
            buf.writeLong(invite.id());
            buf.writeUtf(clip(invite.ship(), CrewChannels.MAX_NAME), CrewChannels.MAX_NAME);
            buf.writeUtf(clip(invite.role(), CrewChannels.MAX_ROLE), CrewChannels.MAX_ROLE);
            buf.writeUtf(clip(invite.inviter(), CrewChannels.MAX_NAME), CrewChannels.MAX_NAME);
            buf.writeLong(invite.expiresAtMillis());
        }
        buf.writeVarInt(offered.size());
        for (CrewTransferOffer offer : offered) {
            buf.writeUtf(clip(offer.ship(), CrewChannels.MAX_NAME), CrewChannels.MAX_NAME);
            buf.writeUtf(clip(offer.from(), CrewChannels.MAX_NAME), CrewChannels.MAX_NAME);
        }
        ServerPlayNetworking.send(player, CrewChannels.SNAPSHOT, buf);
    }

    private static void notice(ServerPlayer player, String text) {
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        buf.writeUtf(clip(text), CrewChannels.MAX_TEXT);
        ServerPlayNetworking.send(player, CrewChannels.NOTICE, buf);
        LOG.info("notice {} {}", player.getGameProfile().getName(), clip(text));
    }

    private static String clip(String text) {
        return clip(text, CrewChannels.MAX_TEXT);
    }

    private static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String verbName(int verb) {
        return switch (verb) {
            case CrewChannels.INVITE -> "invite";
            case CrewChannels.CANCEL -> "cancel";
            case CrewChannels.REMOVE -> "remove";
            case CrewChannels.ROLE -> "role";
            case CrewChannels.LEAVE -> "leave";
            case CrewChannels.TRANSFER -> "transfer";
            case CrewChannels.TRANSFER_ACCEPT -> "transfer-accept";
            case CrewChannels.TRANSFER_DECLINE -> "transfer-decline";
            case CrewChannels.ACCEPT -> "accept";
            case CrewChannels.DECLINE -> "decline";
            case CrewChannels.POLICY -> "policy";
            default -> "unknown";
        };
    }
}
