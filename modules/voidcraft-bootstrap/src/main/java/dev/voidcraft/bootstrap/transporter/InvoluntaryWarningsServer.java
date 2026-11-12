package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;

/**
 * What an involuntary transport's target and their ship are told (ADR-0156 D5, plan section 11.4), on a live server:
 * the target's banner and countdown on {@code voidcraft:transporter_warning}, the pulsing {@code involuntary_warning}
 * cue played at them once a second for them and everyone near, and the {@code HOSTILE_TRANSPORTER_LOCK} alert to their
 * ship's crew. The shimmer on their body is the transport cycle's own, sent to everyone near its anchors. Nothing here
 * names who is beaming them, or from where.
 */
public final class InvoluntaryWarningsServer implements TransportOperations.InvoluntaryWarnings {

    /** How often the warning sounds at the target, ticks. */
    public static final int SOUND_EVERY_TICKS = 20;

    private final MinecraftServer server;
    private final ShipAlertSystem alerts;
    private final Map<UUID, Long> warnedUntil = new HashMap<>();

    /**
     * @param server the running server
     * @param alerts the ships' alerts
     */
    public InvoluntaryWarningsServer(MinecraftServer server, ShipAlertSystem alerts) {
        this.server = Objects.requireNonNull(server, "server");
        this.alerts = Objects.requireNonNull(alerts, "alerts");
    }

    @Override
    public void warn(UUID target, ShipKey targetShip, ShipKey operatorShip, int commitTicks, long tick) {
        warnedUntil.put(target, tick + commitTicks);
        ServerPlayer player = server.getPlayerList().getPlayer(target);
        if (player != null) {
            TransporterNetworking.sendWarning(player, commitTicks);
            sound(player);
        }
        alerts.raise(targetShip, ShipAlertKind.HOSTILE_TRANSPORTER_LOCK, Optional.empty(), AlertLevel.CRITICAL,
                new TickStamp(tick));
    }

    @Override
    public void ended(UUID target, boolean moved) {
        if (warnedUntil.remove(target) != null) {
            ServerPlayer player = server.getPlayerList().getPlayer(target);
            if (player != null) {
                TransporterNetworking.sendWarning(player, 0);
            }
        }
    }

    /**
     * Sounds each warning still running, once a second; forgets one well past its commit.
     *
     * @param tick the server tick
     */
    public void tick(long tick) {
        var each = warnedUntil.entrySet().iterator();
        while (each.hasNext()) {
            Map.Entry<UUID, Long> warning = each.next();
            if (tick > warning.getValue() + SOUND_EVERY_TICKS) {
                each.remove();
                continue;
            }
            if (tick % SOUND_EVERY_TICKS == 0 && tick < warning.getValue()) {
                ServerPlayer player = server.getPlayerList().getPlayer(warning.getKey());
                if (player != null) {
                    sound(player);
                }
            }
        }
    }

    /** @return how many warnings are running, for diagnostics */
    public int running() {
        return warnedUntil.size();
    }

    private static void sound(ServerPlayer player) {
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                CombatSounds.event(CombatCue.TRANSPORTER_INVOLUNTARY_WARNING), SoundSource.PLAYERS, 0.9f, 1.0f);
    }
}
