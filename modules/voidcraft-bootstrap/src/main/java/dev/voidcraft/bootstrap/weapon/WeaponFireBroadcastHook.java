package dev.voidcraft.bootstrap.weapon;

import dev.voidcraft.adapter.fabric.weapon.WeaponFireBroadcast;
import dev.voidcraft.adapter.fabric.weapon.WeaponFirePacket;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.weapon.WeaponFireEffectHook;
import dev.voidcraft.domain.weapon.WeaponFireEvent;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;

/**
 * Turns a committed Issue #25 fire attempt into the client-visible tracer packet, mirroring
 * {@code ShieldImpactBroadcastHook} exactly: composition-root code by construction, reading
 * already-committed domain state, converting the ship-local shot geometry into the world points
 * the interest test needs, and handing plain values to the Fabric transport module. It names no
 * {@code FriendlyByteBuf} and encodes nothing — ADR-0002 Decision D1 forbids this module
 * {@code net.minecraft.network} precisely so the module that can reach the domain cannot also
 * speak the wire.
 */
public final class WeaponFireBroadcastHook implements WeaponFireEffectHook {

    private final MinecraftServer server;
    private final ReplicatedShips ships;

    /**
     * @param server the running server, used to find the players near a shot
     * @param ships the adapter that owns the {@code ShipKey}-to-engine-id mapping and transforms
     */
    public WeaponFireBroadcastHook(MinecraftServer server, ReplicatedShips ships) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
    }

    @Override
    public void onWeaponFire(WeaponFireEvent event) {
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
        ShipFrame live = frame.orElseThrow();
        // The interest test needs a world point, but the payload itself carries the shot's
        // ship-local geometry, not this moment's world transform: a receiving client rebuilds the
        // world position from its own current render transform, so a tracer stays welded to a
        // moving or rotating ship instead of drawing at the position the ship was in when this
        // packet was sent.
        WorldPoint originWorld = live.toWorld(event.originModel());
        // ADR-0067: the same two committed points in world space too, for a client that is not
        // rendering the firing ship — an enemy beyond the range it is sent ships at.
        WorldPoint endpointWorld = live.toWorld(event.endpointModel());
        WeaponFireBroadcast.broadcast(
                server,
                live.dimension().namespace(),
                live.dimension().path(),
                originWorld.x(),
                originWorld.y(),
                originWorld.z(),
                new WeaponFirePacket.Payload(
                        engineId.get(),
                        event.kind().ordinal(),
                        event.hit(),
                        event.originModel().x(),
                        event.originModel().y(),
                        event.originModel().z(),
                        event.endpointModel().x(),
                        event.endpointModel().y(),
                        event.endpointModel().z(),
                        originWorld.x(),
                        originWorld.y(),
                        originWorld.z(),
                        endpointWorld.x(),
                        endpointWorld.y(),
                        endpointWorld.z()));
    }
}
