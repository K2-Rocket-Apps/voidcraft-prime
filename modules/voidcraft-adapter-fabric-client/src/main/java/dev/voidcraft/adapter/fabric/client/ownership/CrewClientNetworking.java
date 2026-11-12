package dev.voidcraft.adapter.fabric.client.ownership;

import dev.voidcraft.adapter.fabric.ownership.CrewChannels;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Asks the server for this player's crew and sends the page's presses. A malformed snapshot is dropped.
 */
public final class CrewClientNetworking {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/ownership");

    private CrewClientNetworking() {
    }

    /** Registers the receivers and clears the snapshot when the connection ends. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(CrewChannels.NOTICE, (client, handler, buf, sender) -> {
            String text;
            try {
                text = buf.readUtf(CrewChannels.MAX_TEXT);
            } catch (RuntimeException malformed) {
                return;
            }
            client.execute(() -> {
                LOG.info("crew notice {} {}", client.getUser().getName(), text);
                CrewNoticeHud.offer(text);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(CrewChannels.SNAPSHOT, (client, handler, buf, sender) -> {
            Snapshot snapshot;
            try {
                snapshot = read(buf);
            } catch (RuntimeException malformed) {
                return;
            }
            if (snapshot == null) {
                return;
            }
            client.execute(() -> apply(client, snapshot));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            CrewClientState.clear();
            CrewNoticeHud.clear();
        }));
    }

    /** @param kind {@link CrewChannels#INBOX} or {@link CrewChannels#DESK} */
    public static void query(int kind) {
        if (Minecraft.getInstance().getConnection() == null) {
            return;
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        buf.writeByte(kind);
        ClientPlayNetworking.send(CrewChannels.QUERY, buf);
    }

    /**
     * The press the Captain's page and the inbox both use.
     *
     * @param verb which command
     * @param name a player name, or empty
     * @param role a rank or {@code on}/{@code off}, or empty
     * @param id an invitation, or zero
     */
    public static void act(int verb, String name, String role, long id) {
        if (Minecraft.getInstance().getConnection() == null) {
            return;
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        buf.writeByte(verb);
        buf.writeUtf(name == null ? "" : name, CrewChannels.MAX_NAME);
        buf.writeUtf(role == null ? "" : role, CrewChannels.MAX_ROLE);
        buf.writeLong(id);
        ClientPlayNetworking.send(CrewChannels.ACTION, buf);
    }

    /** @param action a page press */
    public static void act(CrewCaptainController.Action action) {
        act(action.verb(), action.name(), action.role(), action.id());
    }

    private static void apply(Minecraft client, Snapshot snapshot) {
        String who = client.getUser().getName();
        if (snapshot.kind == CrewChannels.INBOX) {
            CrewClientState.inbox(snapshot.inbox, snapshot.transfers);
            LOG.info("crew inbox {} {} offers {}", who, snapshot.inbox.size(), snapshot.transfers.size());
        } else if (snapshot.kind == CrewChannels.DESK) {
            CrewClientState.desk(snapshot.roster, snapshot.helm, snapshot.hull, snapshot.officer);
        } else if (snapshot.kind == CrewChannels.REPLY) {
            CrewClientState.reply(snapshot.roster);
            LOG.info("crew reply {} {}", who, snapshot.roster);
        }
    }

    private static Snapshot read(FriendlyByteBuf buf) {
        int kind = buf.readByte();
        Snapshot snapshot = new Snapshot();
        snapshot.kind = kind;
        if (kind == CrewChannels.REPLY || kind == CrewChannels.DESK) {
            snapshot.roster = buf.readUtf(CrewChannels.MAX_TEXT);
            if (kind == CrewChannels.DESK) {
                snapshot.helm = buf.readBoolean();
                snapshot.hull = buf.readBoolean();
                snapshot.officer = buf.readBoolean();
            }
            return snapshot;
        }
        if (kind != CrewChannels.INBOX) {
            return null;
        }
        int count = buf.readVarInt();
        if (count < 0 || count > CrewChannels.MAX_INVITES) {
            return null;
        }
        List<CrewClientState.Invite> rows = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            rows.add(new CrewClientState.Invite(buf.readLong(), buf.readUtf(CrewChannels.MAX_NAME),
                    buf.readUtf(CrewChannels.MAX_ROLE), buf.readUtf(CrewChannels.MAX_NAME), buf.readLong()));
        }
        int offers = buf.readVarInt();
        if (offers < 0 || offers > CrewChannels.MAX_INVITES) {
            return null;
        }
        List<CrewClientState.TransferOffer> transfers = new ArrayList<>();
        for (int index = 0; index < offers; index++) {
            transfers.add(new CrewClientState.TransferOffer(buf.readUtf(CrewChannels.MAX_NAME),
                    buf.readUtf(CrewChannels.MAX_NAME)));
        }
        snapshot.inbox = rows;
        snapshot.transfers = transfers;
        return snapshot;
    }

    private static final class Snapshot {
        private int kind;
        private String roster = "";
        private boolean helm;
        private boolean hull;
        private boolean officer;
        private List<CrewClientState.Invite> inbox = List.of();
        private List<CrewClientState.TransferOffer> transfers = List.of();
    }
}
