package dev.voidcraft.adapter.vs.client.drag;

import dev.voidcraft.model.physics.TeleportTurn;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalLong;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;

/**
 * Keeps Valkyrien Skies' client-side entity dragger from carrying a player by a hull's teleport (Issue #43, ADR-0171
 * D2 and its note on module-rules). Seen live on 2026-11-21: a warp jump moved the Endeavour 5,600 km and turned her
 * to face her lane; the server placed her pilot on her bridge at once, and his client got that placement before the
 * hull's new transform. When the transform came, the dragger moved him by the whole jump a second time, 8,000 km into
 * unbuilt space; his movement packets then had the server build chunks there on its own thread for seconds at a time,
 * and the warp bubble counted him overboard.
 *
 * <p>The guard runs once a client tick, before the level's entities are dragged. It forgets the local player's drag
 * state when the ship he last stood on is more than {@link #TELEPORT_METRES} from him, or moved further than that in
 * one tick: neither happens to a hull in flight (the fastest a ship drops out of warp is a few metres a tick), so only
 * a teleport is affected, and in that case the server's placement is where he belongs. When the new transform reaches
 * the client before the placement does, the drag is the right carry and the placement agrees with it, so nothing is
 * lost by forgetting it then either.
 *
 * <p>Client thread only. No Valkyrien Skies type appears in a public signature.
 */
public final class VsClientDragGuard {

    /** The distance, in metres, beyond which a ship is taken to have teleported rather than flown. */
    public static final double TELEPORT_METRES = dev.voidcraft.contract.warp.WarpRenderMotion.JUMP_METRES;

    private VsClientDragGuard() { }

    /**
     * Forgets an entity's drag state when the ship it last stood on has teleported away from it.
     *
     * @param entity the local player
     * @return the ship forgotten, or empty when the entity keeps its drag state
     */
    public static OptionalLong guard(Entity entity) {
        Objects.requireNonNull(entity, "entity");
        if (!(entity instanceof IEntityDraggingInformationProvider provider)) {
            return OptionalLong.empty();
        }
        EntityDraggingInformation information = provider.getDraggingInformation();
        Long shipId = information.getLastShipStoodOn();
        if (shipId == null) {
            return OptionalLong.empty();
        }
        Ship ship = ValkyrienSkies.getShipById(entity.level(), shipId);
        if (ship == null) {
            return OptionalLong.empty();
        }
        Vector3dc now = ship.getTransform().getPositionInWorld();
        Vector3dc before = ship.getPrevTickTransform().getPositionInWorld();
        boolean jumped = now.distance(before) > TELEPORT_METRES
                || TeleportTurn.teleported(turnDegrees(ship.getTransform().getShipToWorldRotation(),
                        ship.getPrevTickTransform().getShipToWorldRotation()));
        boolean away = now.distance(entity.getX(), entity.getY(), entity.getZ()) > TELEPORT_METRES;
        if (!jumped && !away) {
            return OptionalLong.empty();
        }
        information.setLastShipStoodOn(null);
        information.setTicksSinceStoodOnShip(EntityDraggingInformation.TICKS_TO_DRAG_ENTITIES);
        information.setAddedMovementLastTick(new Vector3d());
        information.setAddedYawRotLastTick(0);
        information.setRelativePositionOnShip(null);
        return OptionalLong.of(shipId);
    }

    /**
     * A diagnostic line per loaded client ship (Issue #43's live harness): her tick, previous-tick and render positions
     * and her yaw, beside the player's position, so a run can compare what the client draws with what the server
     * placed.
     *
     * @param client the client
     * @return one line a ship, empty when there is no level
     */
    public static List<String> describe(Minecraft client) {
        List<String> lines = new ArrayList<>();
        if (client.level == null || client.player == null) {
            return lines;
        }
        for (ClientShip ship : ValkyrienSkies.getShipWorld(client).getLoadedShips()) {
            Vector3dc tick = ship.getTransform().getPositionInWorld();
            Vector3dc prev = ship.getPrevTickTransform().getPositionInWorld();
            Vector3dc render = ship.getRenderTransform().getPositionInWorld();
            lines.add(String.format(Locale.ROOT,
                    "ship %d tick=(%.1f, %.1f, %.1f) yaw=%.1f prev=(%.1f, %.1f, %.1f) render=(%.1f, %.1f, %.1f)"
                            + " renderYaw=%.1f player=(%.1f, %.1f, %.1f)",
                    ship.getId(), tick.x(), tick.y(), tick.z(), yaw(ship.getTransform().getShipToWorldRotation()),
                    prev.x(), prev.y(), prev.z(), render.x(), render.y(), render.z(),
                    yaw(ship.getRenderTransform().getShipToWorldRotation()), client.player.getX(),
                    client.player.getY(), client.player.getZ()));
        }
        return lines;
    }

    private static double yaw(Quaterniondc rotation) {
        Vector3d bow = rotation.transform(new Vector3d(0, 0, 1));
        return Math.toDegrees(Math.atan2(bow.x, bow.z));
    }

    /** {@link TeleportTurn#degrees} between two of her rotations. */
    public static double turnDegrees(Quaterniondc a, Quaterniondc b) {
        return TeleportTurn.degrees(a.x(), a.y(), a.z(), a.w(), b.x(), b.y(), b.z(), b.w());
    }
}
