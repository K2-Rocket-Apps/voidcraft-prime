package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.fabric.automation.AutomationNetworking;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetChannel;
import dev.voidcraft.adapter.fabric.bridge.TacticalGunPacket;
import dev.voidcraft.adapter.fabric.bridge.TargetSetPacket;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPosePacket;
import dev.voidcraft.adapter.fabric.navigation.NavMapNetworking;
import dev.voidcraft.adapter.fabric.power.PowerPanelNetwork;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.resources.ResourceLocation;

/**
 * When a held player's client reports their feet in her frame (Issue #513), as {@link CrewGravityClient} sends them.
 *
 * <p>After each movement packet on {@link CrewGravityPosePacket.Pace}'s pace. And (2027-01-01) at once, ahead of
 * anything the server judges by where they stand: a block used, a console key, a console's own order. The server
 * believes a report for {@code CrewGravityHook.POSE_FRESH_TICKS} (4) of its ticks and judges a held player without a
 * fresh one nowhere, so a slow client, whose ticks run in one burst a frame, lost clicks: at 350 ms a frame its last
 * kept report was older than that whenever the click came. Sent just ahead, it reaches the server's thread just ahead
 * of what it authorizes, whatever the frame time or the ping. At most one report a client tick all told.
 */
public final class HeldPoseReports {

    /** Console orders that reach a console's station command, whose context the server checks where they stand. */
    private static final Set<ResourceLocation> JUDGED_CHANNELS = Set.of(TacticalGunPacket.CHANNEL,
            TargetSetPacket.CHANNEL, TacticalFleetChannel.CHANNEL, DroneConsoleNetwork.ORDER, PowerPanelNetwork.ORDER,
            AutomationNetworking.EDIT, NavMapNetworking.ROUTE);

    private final CrewGravityPosePacket.Pace pace = new CrewGravityPosePacket.Pace();
    /** Client ticks ended: a key pressed on a screen between two ticks counts with the tick that follows it. */
    private long tick;

    /**
     * The report a hold makes now, when there is one.
     *
     * @param active whether this client holds them in a ship's frame
     * @param serverHeld whether the server last said a field holds them
     * @param ship the ship this client holds them on
     * @param serverShip the ship the server named
     * @param feet their feet in her frame
     * @param moves the server position packets handled on this connection
     * @return the report, empty unless both ends hold them on the same ship
     */
    public static Optional<CrewGravityPosePacket.Pose> held(boolean active, boolean serverHeld, long ship,
            long serverShip, ModelPoint feet, long moves) {
        return active && serverHeld && ship == serverShip && ship != 0L
                ? Optional.of(new CrewGravityPosePacket.Pose(ship, feet, moves)) : Optional.empty();
    }

    /**
     * Whether the server judges a packet by where the player stands (so a held player's feet must be fresh).
     *
     * @param packet the packet's class
     * @param channel the channel of a custom payload, empty for any other packet
     * @return true for a block or item used, an entity struck or used, a block broken, a menu click or a console key,
     *     and a console's own order
     */
    public static boolean judged(Class<?> packet, Optional<ResourceLocation> channel) {
        Objects.requireNonNull(packet, "packet");
        Objects.requireNonNull(channel, "channel");
        if (channel.isPresent()) {
            return JUDGED_CHANNELS.contains(channel.get());
        }
        return ServerboundUseItemOnPacket.class.isAssignableFrom(packet)
                || ServerboundUseItemPacket.class.isAssignableFrom(packet)
                || ServerboundInteractPacket.class.isAssignableFrom(packet)
                || ServerboundPlayerActionPacket.class.isAssignableFrom(packet)
                || ServerboundContainerButtonClickPacket.class.isAssignableFrom(packet)
                || ServerboundContainerClickPacket.class.isAssignableFrom(packet);
    }

    /**
     * Right after the movement packet.
     *
     * @return the report to send, empty when none is due
     */
    public Optional<CrewGravityPosePacket.Pose> afterMovement(Optional<CrewGravityPosePacket.Pose> held,
            double worldX, double worldY, double worldZ) {
        return held.filter(pose -> pace.due(pose, worldX, worldY, worldZ, tick));
    }

    /**
     * Ahead of a packet leaving.
     *
     * @return the report to send first, empty when none is needed
     */
    public Optional<CrewGravityPosePacket.Pose> beforeSend(Class<?> packet, Optional<ResourceLocation> channel,
            Optional<CrewGravityPosePacket.Pose> held, double worldX, double worldY, double worldZ) {
        return judged(packet, channel) ? beforeAction(held, worldX, worldY, worldZ) : Optional.empty();
    }

    /**
     * Ahead of an order the server judges by where the player stands that {@link #judged} cannot tell from its
     * channel (a ship computer's call).
     *
     * @return the report to send first, empty when none is needed
     */
    public Optional<CrewGravityPosePacket.Pose> beforeAction(Optional<CrewGravityPosePacket.Pose> held,
            double worldX, double worldY, double worldZ) {
        return held.filter(pose -> pace.dueBeforeAction(pose, worldX, worldY, worldZ, tick));
    }

    /** A client tick ended. */
    public void tickEnded() {
        tick++;
    }

    /** The hold ended: the next report goes at once. */
    public void reset() {
        pace.reset();
    }
}
