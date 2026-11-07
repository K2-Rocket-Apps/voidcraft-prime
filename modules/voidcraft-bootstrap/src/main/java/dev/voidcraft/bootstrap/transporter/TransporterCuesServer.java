package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.application.hullfield.ShipOccupancy;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;

/**
 * The transporter cues the server plays from its own outcomes (plan section 15.1), where a cycle event has no place to
 * carry them: the intruder alert to a boarded ship's crew aboard her, and an emergency extraction's ping to its holder
 * and to those aboard their home ship. Each is played to a player as a notify sound, so nobody outside hears it.
 */
public final class TransporterCuesServer {

    private final MinecraftServer server;
    private final Function<UUID, ShipOccupancy.Answer> occupancy;

    /**
     * @param server the running server
     * @param occupancy where the server counts each player
     */
    public TransporterCuesServer(MinecraftServer server, Function<UUID, ShipOccupancy.Answer> occupancy) {
        this.server = Objects.requireNonNull(server, "server");
        this.occupancy = Objects.requireNonNull(occupancy, "occupancy");
    }

    /**
     * Plays the intruder alert to everyone aboard the boarded ship (plan section 11.5: ship-scoped, her defending
     * crew).
     *
     * @param ship the boarded ship
     */
    public void intruded(ShipKey ship) {
        aboard(ship, CombatCue.TRANSPORTER_INTRUDER_ALERT, 1.0f);
    }

    /**
     * Plays an emergency extraction's ping to its holder and to everyone aboard their home ship, the console's crew
     * among them.
     *
     * @param holder the communicator's holder
     * @param home their home ship
     */
    public void emergency(UUID holder, ShipKey home) {
        ServerPlayer player = server.getPlayerList().getPlayer(holder);
        if (player != null) {
            player.playNotifySound(CombatSounds.event(CombatCue.TRANSPORTER_EMERGENCY_RECALL), SoundSource.PLAYERS,
                    0.9f, 1.0f);
        }
        aboard(home, CombatCue.TRANSPORTER_EMERGENCY_RECALL, 0.6f, holder);
    }

    private void aboard(ShipKey ship, CombatCue cue, float volume, UUID... except) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator() || java.util.Arrays.asList(except).contains(player.getUUID())
                    || occupancy.apply(player.getUUID()).aboard().filter(ship::equals).isEmpty()) {
                continue;
            }
            player.playNotifySound(CombatSounds.event(cue), SoundSource.PLAYERS, volume, 1.0f);
        }
    }
}
