package dev.voidcraft.application.transporter;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.transporter.TransportCycleListener;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportCycleEvent;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportOperationKind;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Turns the authoritative moments of every transport into {@link TransportCycleEvent}s for the players near it
 * (ADR-0152 Amendment 5, plan section 14.5). It hears what {@code TransportOperations} decided and re-reads the ships'
 * frames, so a column drawn over a moving deck follows the deck; it decides nothing about the transport itself. An
 * end on a ship also names her by the engine's id and the feet on her deck, so a client can carry the beam with her
 * between updates (#1114); an end in the open world names no ship.
 *
 * <p>A START when ENERGIZE is accepted, an UPDATE every {@value #UPDATE_EVERY_TICKS} ticks while the operation runs
 * (which is also what a player arriving late is first sent), a COMMIT the tick the passengers move, and a COMPLETE or
 * ABORT when it ends. An operation nothing ended is dropped after {@value #STALE_TICKS} ticks. Server thread only.
 */
public final class TransportCycleBroadcaster implements TransportCycleListener {

    /** How often a running operation's anchors are sent again. */
    public static final int UPDATE_EVERY_TICKS = 2;
    /** How long an operation is followed without an end. */
    public static final int STALE_TICKS = 400;
    /** How far from any anchor a player is sent the event, in metres. */
    public static final double AUDIENCE_METRES = 64.0;

    /** Where the events go. */
    @FunctionalInterface
    public interface Sink {
        /**
         * @param dimension the dimension the anchors are in
         * @param anchors every leg's source and destination, world space
         * @param radiusMetres how far from an anchor a player hears it
         * @param event the event
         */
        void send(DimensionKey dimension, List<WorldPoint> anchors, double radiusMetres, TransportCycleEvent event);
    }

    private final ShipDirectory directory;
    private final ShipStatePort state;
    private final Function<ShipKey, Optional<Long>> engineIds;
    private final Sink sink;
    private final Map<TransportOperationId, Active> active = new LinkedHashMap<>();

    /**
     * @param directory resolves the legs' ships
     * @param state their frames
     * @param engineIds the engine's id for a ship, the one the client knows her by; empty when there is none, and then
     *     her end is sent by its place alone
     * @param sink where events go
     */
    public TransportCycleBroadcaster(ShipDirectory directory, ShipStatePort state,
            Function<ShipKey, Optional<Long>> engineIds, Sink sink) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.state = Objects.requireNonNull(state, "state");
        this.engineIds = Objects.requireNonNull(engineIds, "engineIds");
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    @Override
    public void started(TransportOperationId operation, List<Leg> legs, long tick) {
        started(operation, legs, tick, TransportOperationKind.VOLUNTARY, TransportCycleEvent.STANDARD_COMMIT);
    }

    @Override
    public void started(TransportOperationId operation, List<Leg> legs, long tick, TransportOperationKind kind,
            int commitTick) {
        List<Leg> kept = List.copyOf(legs.subList(0, Math.min(legs.size(), TransportCycleEvent.MAX_LEGS)));
        Active entry = new Active(kept, tick, TransportCycleEvent.Look.of(kind),
                Math.max(1, Math.min(TransportCycleEvent.MAX_COMMIT, commitTick)), false);
        active.put(operation, entry);
        emit(TransportCycleEvent.Kind.START, operation, entry, tick);
    }

    @Override
    public void committed(TransportOperationId operation, List<UUID> moved, long tick) {
        Active entry = active.get(operation);
        if (entry != null) {
            entry = entry.moved();
            active.put(operation, entry);
            emit(TransportCycleEvent.Kind.COMMIT, operation, entry, tick);
        }
    }

    @Override
    public void ended(TransportOperationId operation, boolean completed, long tick) {
        Active entry = active.remove(operation);
        if (entry != null) {
            emit(completed ? TransportCycleEvent.Kind.COMPLETE : TransportCycleEvent.Kind.ABORT, operation,
                    completed ? entry.moved() : entry, tick);
        }
    }

    /**
     * Sends each running operation's anchors again, on its update ticks; once a tick.
     *
     * @param tick the server tick
     */
    public void tick(long tick) {
        Iterator<Map.Entry<TransportOperationId, Active>> each = active.entrySet().iterator();
        while (each.hasNext()) {
            Map.Entry<TransportOperationId, Active> next = each.next();
            long age = tick - next.getValue().startTick();
            if (age > STALE_TICKS) {
                each.remove();
                continue;
            }
            if (age > 0 && age % UPDATE_EVERY_TICKS == 0) {
                emit(TransportCycleEvent.Kind.UPDATE, next.getKey(), next.getValue(), tick);
            }
        }
    }

    /** @return how many operations are followed */
    public int activeCount() {
        return active.size();
    }

    private void emit(TransportCycleEvent.Kind kind, TransportOperationId operation, Active entry, long tick) {
        List<TransportCycleEvent.Leg> legs = new ArrayList<>();
        List<WorldPoint> anchors = new ArrayList<>();
        DimensionKey dimension = null;
        for (Leg leg : entry.legs()) {
            DimensionKey endDimension;
            WorldPoint end;
            Optional<TransportCycleEvent.Deck> endDeck = Optional.empty();
            if (leg.destination() instanceof TransportAnchor.Ship deck) {
                Optional<ShipFrame> to = frame(deck.ship());
                if (to.isEmpty()) {
                    continue;
                }
                endDimension = to.get().dimension();
                end = to.get().toWorld(deck.feet());
                endDeck = deckOf(deck);
            } else {
                TransportAnchor.World open = (TransportAnchor.World) leg.destination();
                endDimension = open.dimension();
                end = open.feet();
            }
            DimensionKey legDimension;
            WorldPoint start;
            Optional<TransportCycleEvent.Deck> startDeck = Optional.empty();
            if (leg.from() instanceof TransportAnchor.Ship ship) {
                Optional<ShipFrame> from = frame(ship.ship());
                if (from.isEmpty()) {
                    continue;
                }
                legDimension = from.get().dimension();
                start = from.get().toWorld(ship.feet());
                startDeck = deckOf(ship);
            } else {
                TransportAnchor.World world = (TransportAnchor.World) leg.from();
                legDimension = world.dimension();
                start = world.feet();
            }
            if (!legDimension.equals(endDimension)) {
                continue;
            }
            if (dimension == null) {
                dimension = legDimension;
            } else if (!dimension.equals(legDimension)) {
                continue;
            }
            legs.add(new TransportCycleEvent.Leg(leg.actor(),
                    Optional.of(new TransportCycleEvent.End(start, startDeck)),
                    Optional.of(new TransportCycleEvent.End(end, endDeck))));
            anchors.add(start);
            anchors.add(end);
        }
        if (dimension == null) {
            return;
        }
        int sequenceTick = (int) Math.min(Integer.MAX_VALUE, Math.max(0, tick - entry.startTick()));
        sink.send(dimension, List.copyOf(anchors), AUDIENCE_METRES,
                new TransportCycleEvent(kind, operation.id(), sequenceTick, legs, entry.look(), entry.commitTick(),
                        entry.committed()));
    }

    /** An end on a ship's deck, named by the engine's id for her; empty when the engine has none for her. */
    private Optional<TransportCycleEvent.Deck> deckOf(TransportAnchor.Ship anchor) {
        return engineIds.apply(anchor.ship()).map(ship -> new TransportCycleEvent.Deck(ship, anchor.feet().x(),
                anchor.feet().y(), anchor.feet().z()));
    }

    private Optional<ShipFrame> frame(ShipKey ship) {
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = state.frameOf(handle.orElseThrow());
        return frame.isAvailable() ? Optional.of(frame.orElseThrow()) : Optional.empty();
    }

    private record Active(List<Leg> legs, long startTick, TransportCycleEvent.Look look, int commitTick,
            boolean committed) {

        private Active moved() {
            return new Active(legs, startTick, look, commitTick, true);
        }
    }
}
