package dev.voidcraft.adapter.fabric.economy;

import dev.voidcraft.application.economy.EconomyDesk;
import java.nio.file.Path;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * The economy's {@link EconomyDesk.PlayerData} over Minecraft's player list: a stamp is the player's
 * {@link EconomyStamp} attachment, and a save is that one player's {@code PlayerList.save}, whose tail tells the desk
 * what was written.
 */
public final class EconomySaves implements EconomyDesk.PlayerData {

    /** Implemented on {@code PlayerList} by {@code PlayerListEconomySaveMixin}. */
    public interface PlayerSaver {
        /** @param player the player whose data to write now */
        void voidcraft$saveOne(ServerPlayer player);
    }

    private static volatile Supplier<EconomyDesk> desks = () -> null;

    private final MinecraftServer server;

    /** @param server the running server */
    public EconomySaves(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    /** @param source the world's desk, or null while none is open */
    public static void useDesks(Supplier<EconomyDesk> source) {
        desks = Objects.requireNonNull(source, "source");
    }

    /**
     * Called from the save hook once a player's file has been written: the stamp read back from that file settles
     * their open trade. A file that cannot be forced or read settles nothing; the next save or login does.
     *
     * @param player whose file
     * @param file the file written
     */
    public static void afterWrite(UUID player, Path file) {
        EconomyDesk desk = desks.get();
        if (desk == null || desk.pendingOf(player).isEmpty()) {
            return;
        }
        OptionalLong stamp = PlayerFileStamp.readDurable(file);
        if (stamp.isPresent()) {
            desk.saved(player, stamp.getAsLong());
        }
    }

    /** Called when a player joins: the stamp their loaded data carries settles any trade a crash left open. */
    public static void joined(ServerPlayer player) {
        EconomyDesk desk = desks.get();
        if (desk != null) {
            desk.saved(player.getUUID(), EconomyStamp.of(player));
        }
    }

    @Override
    public void stamp(UUID player, long seq) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            throw new IllegalStateException("an economy transaction for a player who is not online: " + player);
        }
        EconomyStamp.set(online, seq);
    }

    @Override
    public void save(UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) {
            ((PlayerSaver) server.getPlayerList()).voidcraft$saveOne(online);
        }
    }

    /**
     * Saves a player who is leaving again. Vanilla saves a leaving player before it closes their screen, so whatever
     * that close hands back to their inventory (the sell chest's unsold items) would otherwise be lost.
     *
     * @param player the player whose screen just closed
     */
    public static void saveIfLeaving(ServerPlayer player) {
        if (player.hasDisconnected()) {
            ((PlayerSaver) player.server.getPlayerList()).voidcraft$saveOne(player);
        }
    }
}
