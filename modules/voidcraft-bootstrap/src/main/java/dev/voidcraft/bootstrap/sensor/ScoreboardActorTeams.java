package dev.voidcraft.bootstrap.sensor;

import dev.voidcraft.domain.iff.ActorTeams;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.Team;

/**
 * The scoreboard team of every online player, as the IFF assessment's allegiance (Issue #224).
 *
 * <p>Only an online player can hold a seat, so walking the player list is exactly the set of actors
 * the assessment can be asked about. A player on no team is absent, and therefore friendly to
 * nobody by allegiance: a server with no teams configured reads every contact on conduct alone.
 */
public final class ScoreboardActorTeams implements ActorTeams {

    private final MinecraftServer server;

    /** @param server the running server whose scoreboard and player list are read */
    public ScoreboardActorTeams(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public Map<ActorKey, String> teams() {
        Map<ActorKey, String> teams = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Team team = player.getTeam();
            if (team != null) {
                teams.put(ActorKeys.fromUuid(player.getUUID()), team.getName());
            }
        }
        return teams;
    }
}
