package dev.voidcraft.application.station;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Runtime-independent P0/P3 driver for the station protocol.
 *
 * <p>Fabric supplies only the tick at the composition boundary; this class names no Minecraft or
 * Valkyrien Skies type. P0 applies the lifecycle fence — leases released, crew suspended, queued
 * work invalidated — before P3 admits anything, so a command submitted against a ship that left
 * {@code ACTIVE} this tick can never be drained against it.
 *
 * <p>Expiry runs at the top of P3 rather than on its own timer. A lease that lapsed between ticks
 * must be gone before the first command of this tick is validated against it, and a sweep that
 * ran afterwards would admit one tick of commands from an operator who had already timed out.
 */
@CalledOn(ThreadRole.GAME)
public final class StationTickDriver implements ShipLifecycleListener {

    private final StationProtocol protocol;
    private final StationCommandBus bus;
    private final List<CommandAcknowledgement> fenceAcknowledgements = new ArrayList<>();

    /**
     * @param protocol the session and lease authority
     * @param bus the command pipeline
     */
    public StationTickDriver(StationProtocol protocol, StationCommandBus bus) {
        this.protocol = Objects.requireNonNull(protocol, "protocol");
        this.bus = Objects.requireNonNull(bus, "bus");
    }

    /**
     * Records the live incarnation of every active ship.
     *
     * @param directory the active set
     */
    @CalledIn(TickPhase.P2_APPLY_STRUCTURE_EVENTS)
    public void bind(ShipDirectory directory) {
        Objects.requireNonNull(directory, "directory");
        for (ShipHandle ship : activeInKeyOrder(directory)) {
            protocol.observe(ship);
        }
    }

    /**
     * Expires lapsed leases and sessions, then drains this tick's admitted commands.
     *
     * @param tick the admitting tick
     * @return every acknowledgement decided this tick, fence invalidations first
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public List<CommandAcknowledgement> ingest(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        protocol.expire(tick);
        List<CommandAcknowledgement> acknowledgements = new ArrayList<>(fenceAcknowledgements);
        fenceAcknowledgements.clear();
        acknowledgements.addAll(bus.drain(tick));
        return List.copyOf(acknowledgements);
    }

    /**
     * Fence acknowledgements produced in P0 and not yet reported.
     *
     * @return the pending acknowledgements
     */
    public List<CommandAcknowledgement> pendingFenceAcknowledgements() {
        return List.copyOf(fenceAcknowledgements);
    }

    @Override
    @CalledIn(TickPhase.P0_RECONCILE_LIFECYCLE)
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        protocol.onLifecycleTransition(transition);
        if (transition.runsLifecycleFence()) {
            fenceAcknowledgements.addAll(
                    bus.invalidate(transition.after().ship(), transition.tick()));
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            bus.releaseShip(transition.after().ship());
        }
    }

    private static List<ShipHandle> activeInKeyOrder(ShipDirectory directory) {
        List<ShipHandle> ships = new ArrayList<>(directory.activeShips());
        ships.sort(Comparator.comparingLong(ship -> ship.ship().value()));
        return ships;
    }
}
