package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.application.hullfield.ShipOccupancy;
import dev.voidcraft.domain.transporter.InhibitorFields;
import dev.voidcraft.model.transporter.InhibitorMode;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Tells each player the transport inhibitor field over the room they stand in (plan section 5.8, ADR-0152 Amendment
 * 18), so their client draws its ripple on the walls around them and nobody else's does. The server decides who is in
 * which room ({@link ShipOccupancy}) and which rooms a working inhibitor holds ({@link InhibitorFields#activeIn}); a
 * player is told only when the answer changes, every {@value #EVERY_TICKS} ticks at most. Server thread only.
 */
public final class InhibitorFieldNotices {

    /** How often a player's room is looked at again, ticks. */
    public static final int EVERY_TICKS = 10;

    private final MinecraftServer server;
    private final Function<UUID, ShipOccupancy.Answer> occupancy;
    private final InhibitorFields fields;
    private final Map<UUID, Integer> told = new HashMap<>();

    /**
     * @param server the running server
     * @param occupancy where each player stands, the hull field system's answer
     * @param fields the ships' inhibitor fields
     */
    public InhibitorFieldNotices(MinecraftServer server, Function<UUID, ShipOccupancy.Answer> occupancy,
            InhibitorFields fields) {
        this.server = Objects.requireNonNull(server, "server");
        this.occupancy = Objects.requireNonNull(occupancy, "occupancy");
        this.fields = Objects.requireNonNull(fields, "fields");
    }

    /**
     * Looks at every player's room on its turn and tells those whose field changed.
     *
     * @param tick the server tick
     */
    public void tick(long tick) {
        if (tick % EVERY_TICKS != 0) {
            return;
        }
        Map<UUID, Integer> seen = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            int mode = modeOf(occupancy.apply(id));
            seen.put(id, mode);
            Integer before = told.get(id);
            if (before == null ? mode != -1 : before != mode) {
                TransporterNetworking.sendInhibitorField(player, mode);
            }
        }
        told.clear();
        told.putAll(seen);
    }

    /** Forgets everyone: a stop, so a new world starts with nobody told anything. */
    public void reset() {
        told.clear();
    }

    private int modeOf(ShipOccupancy.Answer answer) {
        if (answer == null || answer.aboard().isEmpty() || answer.room().isEmpty()) {
            return -1;
        }
        Optional<InhibitorMode> mode = fields.activeIn(answer.aboard().orElseThrow(), answer.room().orElseThrow());
        return mode.map(Enum::ordinal).orElse(-1);
    }
}
