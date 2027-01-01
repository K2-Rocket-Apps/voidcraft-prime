package dev.voidcraft.bootstrap.tractor;

import dev.voidcraft.adapter.fabric.tractor.TractorBeamBroadcast;
import dev.voidcraft.adapter.fabric.tractor.TractorBeamPacket;
import dev.voidcraft.adapter.fabric.tractor.TractorEmitterBroadcast;
import dev.voidcraft.adapter.fabric.tractor.TractorEmitterStatePacket;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.tractor.TractorGroupEvent;
import dev.voidcraft.domain.tractor.TractorGroupHook;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.replication.tractor.TractorBeamCoordinator;
import dev.voidcraft.replication.tractor.TractorBeamProjector;
import dev.voidcraft.replication.tractor.TractorBeamVisual;
import dev.voidcraft.replication.tractor.TractorEmitterPublisher;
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
public final class TractorBeamBroadcastHook implements TractorLinkHook, TractorGroupHook {

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final TractorSystem tractors;
    private final TractorBeamCoordinator coordinator = new TractorBeamCoordinator();
    private final TractorEmitterPublisher emitterPublisher = new TractorEmitterPublisher();
    private final List<TractorGroupEvent> pendingCues = new ArrayList<>();
    /** Each emitter state and group event sent, in the server log (with {@code -Dvoidcraft.bridgeDiagnostics}). */
    private final TractorWireDiagnostics diagnostics = new TractorWireDiagnostics();

    /**
     * @param server the running server, used to find the players near a beam
     * @param ships the adapter that owns the {@code ShipKey}-to-engine-id mapping and frames
     * @param tractors the authoritative tractor system
     */
    public TractorBeamBroadcastHook(MinecraftServer server, ReplicatedShips ships, TractorSystem tractors) {
        this(server, ships, tractors, ship -> false);
    }

    /**
     * @param server the running server, used to find the players near a beam
     * @param ships the adapter that owns the {@code ShipKey}-to-engine-id mapping and frames
     * @param tractors the authoritative tractor system
     * @param powered whether a ship's own power is on (her plant or batteries feed a network), for the lamps a hull
     *     let go with her power on is heard switching back on
     */
    public TractorBeamBroadcastHook(MinecraftServer server, ReplicatedShips ships, TractorSystem tractors,
            java.util.function.Predicate<ShipKey> powered) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.tractors = Objects.requireNonNull(tractors, "tractors");
        this.powered = Objects.requireNonNull(powered, "powered");
    }

    private final java.util.function.Predicate<ShipKey> powered;

    /** The ships an Operations seat is open on, whose emitter states are refreshed even all cold. */
    private java.util.function.Supplier<java.util.Collection<ShipKey>> watched = List::of;

    /**
     * Keeps the emitter states of the ships a console watches fresh on its client, cold or not (the owner's Aeternum
     * bug, 1 January 2027: a cold ship's Operations console lost every emitter, and with them its cones).
     *
     * @param ships the ships an Operations seat is open on, asked once a publish
     */
    public void watchFrom(java.util.function.Supplier<java.util.Collection<ShipKey>> ships) {
        this.watched = Objects.requireNonNull(ships, "ships");
    }

    /**
     * The cue flags of one group event: a RELEASE of a hull whose own power is on says so.
     *
     * @param event the committed event
     * @param powered whether a ship's power is on
     * @return {@link TractorGroupCue}'s flags
     */
    static int flagsOf(TractorGroupEvent event, java.util.function.Predicate<ShipKey> powered) {
        return event.kind() == dev.voidcraft.model.tractor.TractorGroupEventKind.RELEASE
                && event.target().filter(powered).isPresent() ? TractorGroupCue.TARGET_POWERED : 0;
    }

    @Override
    public void onTractorEvent(TractorLinkHook.Event event) {
        coordinator.onTractorEvent(event);
    }

    /** Tractor v2: a committed group event goes out in this tick's P10, after the emitter states. */
    @Override
    public void onGroupEvent(TractorGroupEvent event) {
        if (pendingCues.size() < MAX_CUES_PER_TICK) {
            pendingCues.add(event);
        }
    }

    /** The most group events sent in one tick; more in one tick than this is a fault, and the rest are dropped. */
    static final int MAX_CUES_PER_TICK = 256;

    /**
     * Publishes one tick's beams, in P10.
     *
     * @param tick the publishing tick
     * @return how many ships were put on the wire
     */
    public int publish(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        int beams = coordinator.publish(tractors.linkSources(), tick.tick(),
                ship -> TractorBeamProjector.project(tractors.emittersOf(ship)), this::send);
        emitterPublisher.publish(tractors.emitterShips(), watched.get(), tick.tick(),
                ship -> tractors.emitterSamples(ship, tick), this::sendStates);
        for (TractorGroupEvent event : pendingCues) {
            sendCue(event);
        }
        pendingCues.clear();
        return beams;
    }

    private boolean sendStates(ShipKey source, List<TractorEmitterSample> samples) {
        Optional<Long> sourceId = ships.engineIdFor(source);
        Optional<ShipFrame> frame = frameOf(source);
        if (sourceId.isEmpty() || frame.isEmpty()) {
            return false;
        }
        ShipFrame live = frame.get();
        double[] xyz = new double[Math.max(1, samples.size()) * 3];
        if (samples.isEmpty()) {
            put(xyz, 0, live.worldAnchor());
        }
        for (int index = 0; index < samples.size(); index++) {
            put(xyz, index, live.toWorld(samples.get(index).cell().centreInModel()));
        }
        TractorEmitterBroadcast.sendStates(server, live.dimension().namespace(), live.dimension().path(), xyz,
                new TractorEmitterStatePacket.Payload(sourceId.get(), samples));
        diagnostics.states(sourceId.get(), samples);
        return true;
    }

    private void sendCue(TractorGroupEvent event) {
        Optional<Long> sourceId = ships.engineIdFor(event.source());
        Optional<ShipFrame> frame = frameOf(event.source());
        if (sourceId.isEmpty() || frame.isEmpty()) {
            return;
        }
        long targetId = event.target().flatMap(ships::engineIdFor).orElse(0L);
        ShipFrame live = frame.get();
        List<WorldPoint> points = new ArrayList<>();
        points.add(live.worldAnchor());
        event.lead().ifPresent(cell -> points.add(live.toWorld(cell.centreInModel())));
        event.target().flatMap(this::frameOf).ifPresent(target -> points.add(target.worldAnchor()));
        double[] xyz = new double[points.size() * 3];
        for (int index = 0; index < points.size(); index++) {
            put(xyz, index, points.get(index));
        }
        TractorGroupCue cue = new TractorGroupCue(event.kind(), sourceId.get(), targetId, event.groupId(),
                event.tick().tick(), event.lead(), cap(event.members()), cap(event.called()), event.mode(),
                event.strainTwentieths(), event.heat(), event.durationTicks(), event.reason(),
                flagsOf(event, powered));
        TractorEmitterBroadcast.sendCue(server, live.dimension().namespace(), live.dimension().path(), xyz, cue);
        diagnostics.cue(cue);
    }

    private Optional<ShipFrame> frameOf(ShipKey ship) {
        ShipResult<ShipHandle> handle = ships.directory().resolve(ship);
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = ships.state().frameOf(handle.orElseThrow());
        return frame.isAvailable() ? Optional.of(frame.orElseThrow()) : Optional.empty();
    }

    private static <T> List<T> cap(List<T> cells) {
        return cells.size() > TractorGroupCue.MAX_CELLS ? cells.subList(0, TractorGroupCue.MAX_CELLS) : cells;
    }

    private static void put(double[] xyz, int index, WorldPoint point) {
        xyz[index * 3] = point.x();
        xyz[index * 3 + 1] = point.y();
        xyz[index * 3 + 2] = point.z();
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
