package dev.voidcraft.bootstrap.propulsion;

import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumeBroadcast;
import dev.voidcraft.adapter.fabric.propulsion.ThrusterPlumePacket;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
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
 * {@code WeaponFireBroadcastHook}: it reads already-committed domain state, converts ship-local
 * geometry into the world points the interest test needs, and hands plain values to the Fabric
 * transport module. It names no {@code FriendlyByteBuf} and encodes nothing — ADR-0002 Decision D1
 * forbids this module {@code net.minecraft.network} precisely so the module that can reach the
 * domain cannot also speak the wire.
 *
 * <p>Neither of the two decisions that matter is made here. <b>What</b> may be published is
 * {@link ThrusterPlumeProjector}'s — the visibility floor, the impaired bit, the per-ship cap and
 * its stickiness, and the rule that an exclusion reason never leaves the server. <b>When</b> it is
 * published is {@link ThrusterPlumeCoordinator}'s. This class supplies the ships and the
 * addresses, and does the two things that need a running server: it resolves a ship's frame and it
 * finds the players near it.
 *
 * <p><b>Nothing here runs for a ship that is not being published.</b> Both the projection and the
 * Valkyrien Skies frame lookup happen inside callbacks the coordinator invokes only past its own
 * rate limit, so a tick in which nothing is due costs one map lookup per active ship. A review
 * measured the first draft doing the opposite — projecting and transforming every ship every tick
 * and discarding four fifths of it — at about 11% of ADR-0003's P10 budget for the tier.
 *
 * <p>One-way, like its neighbours: there is no client ingress on this channel at all.
 */
public final class ThrusterPlumeBroadcastHook {

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final SolutionSource solutions;
    private final ThrusterPlumeProjector projector = new ThrusterPlumeProjector();
    private final ThrusterPlumeCoordinator coordinator = new ThrusterPlumeCoordinator();
    private final dev.voidcraft.replication.propulsion.ThrusterPlumeAnchors anchors =
            new dev.voidcraft.replication.propulsion.ThrusterPlumeAnchors();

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
            MinecraftServer server, ReplicatedShips ships, SolutionSource solutions) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == dev.voidcraft.model.ship.ShipLifecycleState.RETIRED) {
                anchors.forget(transition.after().ship());
                coordinator.forget(transition.after().ship());
            }
        });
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
        Map<ShipKey, ShipHandle> addressable = new LinkedHashMap<>();
        for (ShipHandle handle : activeShips) {
            // The engine id is a map lookup the adapter already holds; a ship without one has no
            // client-facing identity to publish under. The frame — which costs a transform read —
            // is resolved later, and only for a ship that is actually being sent.
            Optional<Long> engineId = ships.engineIdFor(handle.ship());
            if (engineId.isPresent()) {
                if (anchors.has(handle.ship())
                        && anchors.existing(handle, engineId.orElseThrow(), tick.tick()).isEmpty()) {
                    anchors.forget(handle.ship());
                    coordinator.forget(handle.ship());
                }
                addressable.put(handle.ship(), handle);
            }
        }
        anchors.prune(tick.tick());
        return coordinator.publish(
                addressable.keySet(),
                tick.tick(),
                (ship, previous) -> plumesOf(addressable.get(ship), previous, tick.tick()),
                (ship, plumes) -> send(addressable.get(ship), plumes, tick.tick()));
    }

    private List<ActuatorPlumeSample> plumesOf(
            ShipHandle handle, List<ActuatorPlumeSample> previouslyPublished, long tick) {
        Optional<Long> engineId = ships.engineIdFor(handle.ship());
        if (engineId.isEmpty()) {
            return List.of();
        }
        Optional<dev.voidcraft.model.space.ModelPoint> anchor = anchors.existing(handle, engineId.get(), tick);
        if (anchor.isEmpty()) {
            var frame = ships.state().frameOf(handle).value().orElse(null);
            if (frame == null || !dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.validAnchor(frame.modelAnchor())) {
                return List.of();
            }
            anchor = Optional.of(anchors.origin(handle, engineId.get(), frame.modelAnchor(), tick));
        }
        var modelAnchor = anchor.orElseThrow();
        return solutions.solutionOf(handle.ship())
                .filter(solution -> solution.ship().equals(handle))
                .map(solution -> projector.project(solution, previouslyPublished, modelAnchor)).orElseGet(List::of);
    }

    /**
     * Sends one ship's set to everyone near one of its nozzles.
     *
     * <p>Reports success whenever the send loop ran, including when nobody was near enough to
     * receive anything. Treating an empty audience as a failure would make the coordinator retry
     * this ship on every tick for as long as it burns alone, and a player who arrives later is
     * covered by the heartbeat within a second. A ship whose engine id or frame cannot be resolved
     * <i>is</i> a failure: the cursor is left untouched so the next tick tries again.
     */
    private boolean send(ShipHandle handle, List<ActuatorPlumeSample> plumes, long tick) {
        if (handle == null) {
            return false;
        }
        Optional<Long> engineId = ships.engineIdFor(handle.ship());
        if (engineId.isEmpty()) {
            return false;
        }
        ShipResult<ShipFrame> frameResult = ships.state().frameOf(handle);
        if (!frameResult.isAvailable()) {
            return false;
        }
        ShipFrame live = frameResult.orElseThrow();
        var anchor = anchors.existing(handle, engineId.get(), tick).orElse(null);
        if (anchor == null) {
            return false;
        }
        // The interest test needs world points, but the payload carries ship-local geometry: a
        // receiving client rebuilds world positions from its own current render transform, so a
        // plume stays welded to a moving or rotating hull instead of drawing where the ship was
        // when the packet was sent.
        ThrusterPlumeBroadcast.broadcast(
                server,
                live.dimension().namespace(),
                live.dimension().path(),
                interestSources(live, plumes, anchor),
                new ThrusterPlumePacket.Payload(engineId.get(), anchor, plumes));
        return true;
    }

    /**
     * The world points the interest test measures from: the nozzles themselves.
     *
     * <p>A hull can be longer than the interest radius, so a sphere centred on the ship's anchor
     * would refuse a player standing on their own aft deck beside a firing engine. For the empty
     * set — the packet that says a ship has stopped burning — there are no nozzles left to measure
     * from, and the anchor is the honest fallback: the audience for a cut is whoever is near the
     * ship.
     *
     * @param live the ship's current frame
     * @param plumes the set being published
     * @return world coordinates, three doubles per source
     */
    static double[] interestSources(
            ShipFrame live, List<ActuatorPlumeSample> plumes, dev.voidcraft.model.space.ModelPoint modelAnchor) {
        if (plumes.isEmpty()) {
            WorldPoint anchor = live.worldAnchor();
            return new double[] {anchor.x(), anchor.y(), anchor.z()};
        }
        double[] sources = new double[plumes.size() * 3];
        for (int index = 0; index < plumes.size(); index++) {
            WorldPoint world = live.toWorld(dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.absolute(
                    plumes.get(index).position(), modelAnchor));
            sources[index * 3] = world.x();
            sources[index * 3 + 1] = world.y();
            sources[index * 3 + 2] = world.z();
        }
        return sources;
    }
}
