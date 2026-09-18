package dev.voidcraft.bootstrap.propulsion;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumeBroadcast;
import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumePacket;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.propulsion.ThrusterPlumeCoordinator;
import dev.voidcraft.replication.propulsion.ThrusterPlumeProjector;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;

/**
 * Turns each tick's committed propulsion solutions into the client-visible plume packets, and is
 * the one place the server decides that a client may be told a ship is burning.
 *
 * <p>Composition-root code by construction, mirroring {@code ShieldImpactBroadcastHook} and
 * {@code WeaponFireBroadcastHook}: it reads already-committed domain state, converts one ship
 * anchor into the world point the interest test needs, and hands plain values to the Fabric
 * transport module. It names no {@code FriendlyByteBuf} and encodes nothing — ADR-0002 Decision D1
 * forbids this module {@code net.minecraft.network} precisely so the module that can reach the
 * domain cannot also speak the wire.
 *
 * <p>Neither of the two decisions that matter is made here. <b>What</b> may be published is
 * {@link ThrusterPlumeProjector}'s — the visibility floor, the impaired bit, the per-ship cap, and
 * the rule that an exclusion reason never leaves the server. <b>When</b> it is published is
 * {@link ThrusterPlumeCoordinator}'s. This class supplies the frame and the addresses, which is
 * exactly the part that needs a running server and therefore the part that cannot be unit-tested
 * without one.
 *
 * <p>One-way, like its neighbours: there is no client ingress on this channel at all.
 */
public final class ThrusterPlumeBroadcastHook {

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final SolutionSource solutions;
    private final ThrusterPlumeProjector projector = new ThrusterPlumeProjector();
    private final ThrusterPlumeCoordinator coordinator = new ThrusterPlumeCoordinator();

    /** Where this tick's committed propulsion answer for one ship comes from. */
    @FunctionalInterface
    public interface SolutionSource {

        /**
         * @param ship the ship
         * @return its latest committed solution, empty when it has not solved yet
         */
        Optional<PropulsionSolution> solutionOf(ShipKey ship);
    }

    /**
     * @param server the running server, used to find the players near a burning ship
     * @param ships the adapter that owns the {@code ShipKey}-to-engine-id mapping and frames
     * @param solutions the committed propulsion state, normally {@code PropulsionSystem::solutionOf}
     */
    public ThrusterPlumeBroadcastHook(
            MinecraftServer server, VsShipAdapter ships, SolutionSource solutions) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
    }

    /**
     * Publishes the plume frame for one tick.
     *
     * @param activeShips the tick's active set
     * @param tick the publishing tick
     * @return how many ships were put on the wire
     */
    public int publish(Iterable<ShipHandle> activeShips, TickStamp tick) {
        Objects.requireNonNull(activeShips, "activeShips");
        Objects.requireNonNull(tick, "tick");
        Map<ShipKey, List<ActuatorPlumeSample>> frame = new LinkedHashMap<>();
        Map<ShipKey, Address> addresses = new LinkedHashMap<>();
        for (ShipHandle handle : activeShips) {
            ShipKey ship = handle.ship();
            Optional<Long> engineId = ships.engineIdFor(ship);
            if (engineId.isEmpty()) {
                continue;
            }
            ShipResult<ShipFrame> frameResult = ships.state().frameOf(handle);
            if (!frameResult.isAvailable()) {
                continue;
            }
            frame.put(ship, plumesOf(ship));
            addresses.put(ship, new Address(engineId.get(), frameResult.orElseThrow()));
        }
        return coordinator.publish(
                frame, tick.tick(), (ship, plumes) -> send(addresses.get(ship), plumes));
    }

    private List<ActuatorPlumeSample> plumesOf(ShipKey ship) {
        return solutions.solutionOf(ship)
                .map(projector::project)
                .orElseGet(List::of);
    }

    /**
     * Sends one ship's set to everyone near it.
     *
     * <p>Reports success whenever the send loop ran, including when nobody was near enough to
     * receive anything. Treating an empty audience as a failure would make the coordinator retry
     * this ship on every tick for as long as it burns alone, and a player who arrives later is
     * covered by the heartbeat within two seconds.
     */
    private boolean send(Address address, List<ActuatorPlumeSample> plumes) {
        if (address == null) {
            return false;
        }
        ShipFrame live = address.frame();
        // The interest test needs a world point, but the payload carries ship-local geometry: a
        // receiving client rebuilds world positions from its own current render transform, so a
        // plume stays welded to a moving or rotating hull instead of drawing where the ship was
        // when the packet was sent.
        ThrusterPlumeBroadcast.broadcast(
                server,
                live.dimension().namespace(),
                live.dimension().path(),
                live.worldAnchor().x(),
                live.worldAnchor().y(),
                live.worldAnchor().z(),
                new ThrusterPlumePacket.Payload(address.engineId(), plumes));
        return true;
    }

    /** Where one ship's packets go: its client-facing id, and the frame the interest test uses. */
    private record Address(long engineId, ShipFrame frame) {
    }
}
