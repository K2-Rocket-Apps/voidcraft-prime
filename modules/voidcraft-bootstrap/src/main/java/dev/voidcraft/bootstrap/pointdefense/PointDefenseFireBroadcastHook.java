package dev.voidcraft.bootstrap.pointdefense;

import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseFireBroadcast;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseFirePacket;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.pointdefense.PointDefenseFireHook;
import dev.voidcraft.domain.pointdefense.PointDefenseVolleyEvent;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;

/**
 * Turns a committed point-defense volley into the client-visible packet, mirroring
 * {@code WeaponFireBroadcastHook}: composition-root code by construction, reading already-committed
 * domain state, converting the ship-local geometry into the world points the interest test needs,
 * and handing plain values to the Fabric transport module. It names no {@code FriendlyByteBuf} and
 * encodes nothing — ADR-0002 Decision D1 forbids this module {@code net.minecraft.network} precisely
 * so the module that can reach the domain cannot also speak the wire.
 *
 * <p>Like the beam hook, the payload carries ship-local geometry rather than this moment's world
 * transform: a receiving client rebuilds the world position from its own current render transform,
 * so a tracer stays welded to a moving or rotating ship. The world positions computed here are used
 * only to decide who is told.
 */
public final class PointDefenseFireBroadcastHook implements PointDefenseFireHook {

    private final MinecraftServer server;
    private final ReplicatedShips ships;

    /**
     * @param server the running server, used to find the players near a firing mount
     * @param ships the adapter that owns the {@code ShipKey}-to-engine-id mapping and transforms
     */
    public PointDefenseFireBroadcastHook(MinecraftServer server, ReplicatedShips ships) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
    }

    @Override
    public void onVolley(PointDefenseVolleyEvent event) {
        Objects.requireNonNull(event, "event");
        Optional<Long> engineId = ships.engineIdFor(event.ship());
        if (engineId.isEmpty()) {
            return;
        }
        Optional<ShipHandle> handle = ships.handleForEngineId(engineId.get());
        if (handle.isEmpty()) {
            return;
        }
        ShipResult<ShipFrame> frame = ships.state().frameOf(handle.get());
        if (!frame.isAvailable()) {
            return;
        }
        Optional<PointDefenseFirePacket.Payload> payload = payloadOf(engineId.get(), event);
        if (payload.isEmpty()) {
            return;
        }
        ShipFrame live = frame.orElseThrow();
        PointDefenseFireBroadcast.broadcast(
                server,
                live.dimension().namespace(),
                live.dimension().path(),
                sourcesOf(live, event),
                payload.get());
    }

    /**
     * What goes on the wire for one committed volley.
     *
     * <p>Package-private and static so the choices it makes are unit-testable: the send path around
     * it needs a running {@code MinecraftServer}, which a plain JVM test cannot build (the same
     * constraint {@code ProjectileBroadcastHookTest} records), and this decision needs nothing.
     *
     * <p>A shot whose target cannot ride the wire — further from its mount than {@link
     * PointDefenseFirePacket#MAX_OFFSET_METRES}, which no engagement range produces — is dropped on
     * its own, and the rest of the volley still goes. Sending a coordinate the client would decode as
     * a different point is worse than drawing nothing for one mount.
     *
     * @param shipId the Valkyrien Skies id of the firing ship, which is the client's identity for it
     * @param event the committed volley
     * @return the payload in the event's shot order, or empty when not one shot could ride the wire,
     *     so that nothing is sent rather than a packet announcing a volley of nothing
     */
    static Optional<PointDefenseFirePacket.Payload> payloadOf(long shipId, PointDefenseVolleyEvent event) {
        Objects.requireNonNull(event, "event");
        List<PointDefenseFirePacket.Shot> shots = new ArrayList<>(event.shots().size());
        for (PointDefenseVolleyEvent.Shot shot : event.shots()) {
            double offsetX = shot.targetModel().x() - shot.originModel().x();
            double offsetY = shot.targetModel().y() - shot.originModel().y();
            double offsetZ = shot.targetModel().z() - shot.originModel().z();
            if (!withinWire(offsetX) || !withinWire(offsetY) || !withinWire(offsetZ)) {
                continue;
            }
            BlockCell cell = shot.originModel().containingCell();
            shots.add(new PointDefenseFirePacket.Shot(
                    cell.x(), cell.y(), cell.z(), offsetX, offsetY, offsetZ, shot.outcome().ordinal()));
        }
        return shots.isEmpty()
                ? Optional.empty()
                : Optional.of(new PointDefenseFirePacket.Payload(shipId, shots));
    }

    /**
     * The world positions the interest test is measured from: one per shot, in the event's order,
     * through the ship's own frame.
     *
     * @param frame the firing ship's live frame
     * @param event the committed volley
     * @return three doubles per shot
     */
    static double[] sourcesOf(ShipFrame frame, PointDefenseVolleyEvent event) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(event, "event");
        double[] sources = new double[event.shots().size() * 3];
        int next = 0;
        for (PointDefenseVolleyEvent.Shot shot : event.shots()) {
            ModelPoint origin = shot.originModel();
            WorldPoint world = frame.toWorld(origin);
            sources[next++] = world.x();
            sources[next++] = world.y();
            sources[next++] = world.z();
        }
        return sources;
    }

    private static boolean withinWire(double metres) {
        return Double.isFinite(metres) && Math.abs(metres) <= PointDefenseFirePacket.MAX_OFFSET_METRES;
    }
}
