package dev.voidcraft.bootstrap.tractor;

import dev.voidcraft.adapter.fabric.tractor.TractorBeamBroadcast;
import dev.voidcraft.adapter.fabric.tractor.TractorBeamPacket;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.replication.tractor.TractorBeamCoordinator;
import dev.voidcraft.replication.tractor.TractorBeamProjector;
import dev.voidcraft.replication.tractor.TractorBeamVisual;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;

/**
 * Turns the tractor system's committed links into the client-visible beam packets (ADR-0073 D1),
 * mirroring {@code ThrusterPlumeBroadcastHook}: it supplies the ships and the addresses; <b>what</b>
 * may be shown is {@link TractorBeamProjector}'s and <b>when</b> is {@link TractorBeamCoordinator}'s.
 *
 * <p>Subscribed to the tractor system as a {@link TractorLinkHook}, so a latch, a mode change and an
 * end reach the coordinator in P8 and go out in the same tick's P10. Both hulls are addressed by the
 * Valkyrien Skies ids a client renders them by; a beam whose target the adapter cannot address (a hull
 * that has just unloaded) is left off the wire, and the client's own stale clock retires it.
 *
 * <p>One-way: there is no client ingress on this channel.
 */
public final class TractorBeamBroadcastHook implements TractorLinkHook {

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final TractorSystem tractors;
    private final TractorBeamCoordinator coordinator = new TractorBeamCoordinator();

    /**
     * @param server the running server, used to find the players near a beam
     * @param ships the adapter that owns the {@code ShipKey}-to-engine-id mapping and frames
     * @param tractors the authoritative tractor system
     */
    public TractorBeamBroadcastHook(MinecraftServer server, ReplicatedShips ships, TractorSystem tractors) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.tractors = Objects.requireNonNull(tractors, "tractors");
    }

    @Override
    public void onTractorEvent(TractorLinkHook.Event event) {
        coordinator.onTractorEvent(event);
    }

    /**
     * Publishes one tick's beams, in P10.
     *
     * @param tick the publishing tick
     * @return how many ships were put on the wire
     */
    public int publish(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        return coordinator.publish(tractors.linkSources(), tick.tick(),
                ship -> TractorBeamProjector.project(tractors.emittersOf(ship)), this::send);
    }

    private boolean send(ShipKey source, List<TractorBeamVisual> beams) {
        Optional<Long> sourceId = ships.engineIdFor(source);
        ShipResult<ShipHandle> sourceHandle = ships.directory().resolve(source);
        if (sourceId.isEmpty() || !sourceHandle.isAvailable()) {
            return false;
        }
        ShipResult<ShipFrame> sourceFrame = ships.state().frameOf(sourceHandle.orElseThrow());
        if (!sourceFrame.isAvailable()) {
            return false;
        }
        ShipFrame live = sourceFrame.orElseThrow();
        List<TractorBeamSample> samples = new ArrayList<>(beams.size());
        List<WorldPoint> ends = new ArrayList<>(beams.size() * 2);
        for (TractorBeamVisual beam : beams) {
            Optional<Long> targetId = ships.engineIdFor(beam.target());
            if (targetId.isEmpty()) {
                continue;
            }
            samples.add(beam.toSample(targetId.get()));
            ends.add(live.toWorld(beam.emitter()));
            ShipResult<ShipHandle> target = ships.directory().resolve(beam.target());
            if (target.isAvailable()) {
                ShipResult<ShipFrame> targetFrame = ships.state().frameOf(target.orElseThrow());
                if (targetFrame.isAvailable()) {
                    ends.add(targetFrame.orElseThrow().toWorld(beam.attachment()));
                }
            }
        }
        if (ends.isEmpty()) {
            ends.add(live.worldAnchor());
        }
        double[] xyz = new double[ends.size() * 3];
        for (int index = 0; index < ends.size(); index++) {
            xyz[index * 3] = ends.get(index).x();
            xyz[index * 3 + 1] = ends.get(index).y();
            xyz[index * 3 + 2] = ends.get(index).z();
        }
        TractorBeamBroadcast.broadcast(server, live.dimension().namespace(), live.dimension().path(), xyz,
                new TractorBeamPacket.Payload(sourceId.get(), samples));
        return true;
    }
}
