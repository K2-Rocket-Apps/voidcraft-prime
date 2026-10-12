package dev.voidcraft.application.crew;

import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.station.StationBindingListener;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Runs the crew framework once a tick, in P3 after the station drain (ADR-0112 D8).
 *
 * <p>In order: answers from the pipeline and the repair gate reported to the actors that are waiting for them;
 * each crewed ship's active state reconciled against the directory; damage-control work synced where its sources
 * moved; then the scheduler's own tick. Lifecycle and station-binding events are only queued here, in the phase
 * they arrive, and applied at the next crew tick, so nothing opens or closes a seat from P0 or P8.
 *
 * <p><b>Cost.</b> Per tick: one answer per action in flight, one lifecycle read per crewed ship, a feed check
 * per crewed ship (three version reads unless something changed), and the scheduler's bounded tick.
 */
@CalledOn(ThreadRole.GAME)
public final class CrewTickDriver implements ShipLifecycleListener, StationBindingListener {

    private final CrewSystem crew;
    private final StationCrewActions actions;
    private final DamageControlCrewFeed feed;
    private final ShipDirectory directory;
    private final Set<ShipKey> retiring = new LinkedHashSet<>();
    private final Set<ShipKey> consolesChanged = new LinkedHashSet<>();

    /**
     * @param crew the crew framework
     * @param actions where its actions go and answers come from
     * @param feed the damage-control producer
     * @param directory each ship's lifecycle state
     */
    public CrewTickDriver(CrewSystem crew, StationCrewActions actions, DamageControlCrewFeed feed,
            ShipDirectory directory) {
        this.crew = Objects.requireNonNull(crew, "crew");
        this.actions = Objects.requireNonNull(actions, "actions");
        this.feed = Objects.requireNonNull(feed, "feed");
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /** @return the crew framework this drives */
    public CrewSystem crew() {
        return crew;
    }

    /** @return where its actions go */
    public StationCrewActions actions() {
        return actions;
    }

    /**
     * One crew tick.
     *
     * @param drained this tick's drained station acknowledgements
     * @param tick the tick
     */
    public void tick(List<CommandAcknowledgement> drained, TickStamp tick) {
        Objects.requireNonNull(drained, "drained");
        Objects.requireNonNull(tick, "tick");
        for (StationCrewActions.Answer answer : actions.collect(drained, tick)) {
            crew.report(answer.actor(), answer.sequence(), answer.outcome(), tick);
        }
        for (ShipKey ship : List.copyOf(retiring)) {
            crew.shipRetired(ship, tick);
            feed.forget(ship);
        }
        retiring.clear();
        for (ShipKey ship : crew.crewedShips()) {
            var state = directory.stateOf(ship);
            boolean active = state.isAvailable() && state.orElseThrow() == ShipLifecycleState.ACTIVE;
            if (active && !crew.active(ship)) {
                crew.shipActive(ship, tick);
            } else if (!active && crew.active(ship)) {
                crew.shipInactive(ship, tick);
                feed.forget(ship);
            }
            if (active && hasDamageControl(ship)) {
                feed.sync(crew, ship, tick);
            }
        }
        for (ShipKey ship : consolesChanged) {
            crew.nudge(ship);
        }
        consolesChanged.clear();
        crew.tick(tick);
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        if (transition.to() == ShipLifecycleState.RETIRED) {
            retiring.add(transition.after().ship());
        }
    }

    @Override
    public void onStationBound(StationDescriptor station, TickStamp tick) {
        consolesChanged.add(station.ship());
    }

    @Override
    public void onStationUnbound(StationDescriptor station, TickStamp tick) {
        consolesChanged.add(station.ship());
    }

    private boolean hasDamageControl(ShipKey ship) {
        for (CrewActor actor : crew.actorsOf(ship)) {
            if (actor.holds(StationRoles.DAMAGE_CONTROL)) {
                return true;
            }
        }
        return false;
    }
}
