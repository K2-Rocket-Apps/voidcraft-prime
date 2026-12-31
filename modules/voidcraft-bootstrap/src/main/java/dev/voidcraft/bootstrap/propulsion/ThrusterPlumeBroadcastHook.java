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
    /** Where each ship's last set went, so that a ship no longer published can still be told she is dark. */
    private final Map<ShipKey, Addressed> addressed = new LinkedHashMap<>();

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
            if (releases(transition)) {
                release(transition.after().ship());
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
                    release(handle.ship());
                }
                addressable.put(handle.ship(), handle);
            }
        }
        anchors.prune(tick.tick());
        addressed.keySet().removeIf(ship -> !anchors.has(ship));
        ThrusterPlumeCoordinator.PlumeSource source = new ThrusterPlumeCoordinator.PlumeSource() {
            @Override
            public List<ActuatorPlumeSample> plumesOf(ShipKey ship, List<ActuatorPlumeSample> previous) {
                return ThrusterPlumeBroadcastHook.this.plumesOf(addressable.get(ship), previous, tick);
            }

            @Override
            public List<ActuatorPlumeSample> stillBurning(ShipKey ship, List<ActuatorPlumeSample> published) {
                return ThrusterPlumeBroadcastHook.this.stillBurning(addressable.get(ship), published, tick);
            }
        };
        return coordinator.publish(
                addressable.keySet(),
                tick.tick(),
                source,
                (ship, plumes, previous) -> send(addressable.get(ship), plumes, previous, tick.tick()));
    }

    /**
     * Whether a lifecycle movement ends this hook's publishing for a ship: she left the active set, or was retired.
     *
     * @param transition the observed movement
     * @return true when she is to be told dark, if she was told she burns, and forgotten
     */
    static boolean releases(dev.voidcraft.model.ship.ShipLifecycleTransition transition) {
        return transition.runsLifecycleFence()
                || transition.to() == dev.voidcraft.model.ship.ShipLifecycleState.RETIRED;
    }

    /**
     * The ship's solution, but only when it was solved for her this tick.
     *
     * <p>A ship whose solve failed keeps her last solution, and P10 publishes no thrust from it
     * ({@code PropulsionSystem.publish} checks the same two things): a plume drawn from it would burn on a ship
     * nothing is pushing, kept alive by the heartbeat for as long as the failure lasts.
     *
     * @param solution her latest committed solution
     * @param ship the incarnation being published
     * @param tick the publishing tick
     * @return the solution, or empty when it is not this tick's for this incarnation
     */
    static Optional<PropulsionSolution> current(
            Optional<PropulsionSolution> solution, ShipHandle ship, TickStamp tick) {
        return solution.filter(solved -> solved.ship().equals(ship) && solved.tick().equals(tick));
    }

    /** Tells whoever was last told a ship burns that she does not, and forgets her. */
    private void release(ShipKey ship) {
        Addressed last = addressed.remove(ship);
        coordinator.release(ship, (key, plumes, previous) -> {
            if (last == null) {
                return false;
            }
            ThrusterPlumeBroadcast.broadcast(server, last.dimensionNamespace(), last.dimensionPath(), last.sources(),
                    new ThrusterPlumePacket.Payload(last.engineId(), last.anchor(), List.of()));
            return true;
        });
        anchors.forget(ship);
    }

    private List<ActuatorPlumeSample> stillBurning(
            ShipHandle handle, List<ActuatorPlumeSample> published, TickStamp tick) {
        if (handle == null) {
            return published;
        }
        Optional<Long> engineId = ships.engineIdFor(handle.ship());
        Optional<dev.voidcraft.model.space.ModelPoint> anchor = engineId.isEmpty() ? Optional.empty()
                : anchors.existing(handle, engineId.get(), tick.tick());
        if (anchor.isEmpty()) {
            // Not the anchor the set was published against, so nothing to compare: the next publication says.
            return published;
        }
        return current(solutions.solutionOf(handle.ship()), handle, tick)
                .map(solution -> projector.stillBurning(solution, published, anchor.orElseThrow()))
                .orElseGet(List::of);
    }

    private List<ActuatorPlumeSample> plumesOf(
            ShipHandle handle, List<ActuatorPlumeSample> previouslyPublished, TickStamp stamp) {
        long tick = stamp.tick();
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
        return current(solutions.solutionOf(handle.ship()), handle, stamp)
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
    private boolean send(ShipHandle handle, List<ActuatorPlumeSample> plumes, List<ActuatorPlumeSample> previous,
            long tick) {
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
        double[] sources = interestSources(live, plumes, previous, anchor);
        ThrusterPlumeBroadcast.broadcast(
                server,
                live.dimension().namespace(),
                live.dimension().path(),
                sources,
                new ThrusterPlumePacket.Payload(engineId.get(), anchor, plumes));
        addressed.put(handle.ship(), new Addressed(engineId.get(), anchor, live.dimension().namespace(),
                live.dimension().path(), sources));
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
        return interestSources(live, plumes, List.of(), modelAnchor);
    }

    static double[] interestSources(ShipFrame live, List<ActuatorPlumeSample> plumes,
            List<ActuatorPlumeSample> previous, dev.voidcraft.model.space.ModelPoint modelAnchor) {
        List<ActuatorPlumeSample> nozzles = new java.util.ArrayList<>(plumes);
        for (ActuatorPlumeSample was : previous) {
            if (ThrusterPlumeCoordinator.survivors(List.of(was), plumes).isEmpty()) {
                nozzles.add(was);
            }
        }
        if (nozzles.isEmpty()) {
            WorldPoint anchor = live.worldAnchor();
            return new double[] {anchor.x(), anchor.y(), anchor.z()};
        }
        // The anchor too, whenever an engine went out: a cut's audience is whoever is near the ship.
        boolean cut = nozzles.size() > plumes.size();
        double[] sources = new double[(nozzles.size() + (cut ? 1 : 0)) * 3];
        for (int index = 0; index < nozzles.size(); index++) {
            WorldPoint world = live.toWorld(dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.absolute(
                    nozzles.get(index).position(), modelAnchor));
            sources[index * 3] = world.x();
            sources[index * 3 + 1] = world.y();
            sources[index * 3 + 2] = world.z();
        }
        if (cut) {
            WorldPoint anchor = live.worldAnchor();
            sources[nozzles.size() * 3] = anchor.x();
            sources[nozzles.size() * 3 + 1] = anchor.y();
            sources[nozzles.size() * 3 + 2] = anchor.z();
        }
        return sources;
    }

    /** Where one ship's last set went: her engine id, its origin, her dimension, and the points it was heard from. */
    private record Addressed(long engineId, dev.voidcraft.model.space.ModelPoint anchor, String dimensionNamespace,
            String dimensionPath, double[] sources) {
    }
}
