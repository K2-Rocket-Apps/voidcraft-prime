package dev.voidcraft.persistence.crew;

import dev.voidcraft.domain.crew.CrewActionPort;
import dev.voidcraft.domain.crew.CrewRolePolicies;
import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.crew.CrewTaskReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Crew state built through the real crew framework, so a sample holds only what the framework can produce. */
final class CrewSamples {

    static final ShipKey SHIP = new ShipKey(31L);
    static final RepairToolId SPLICER = new RepairToolId("voidcraft", "conduit_splicer");

    private CrewSamples() {
    }

    /** A port that answers every action as still in progress, and keeps what it was asked. */
    static final class Port implements CrewActionPort {
        final List<CrewAttempt> dispatched = new ArrayList<>();

        @Override
        public CrewOutcome dispatch(CrewAttempt attempt, TickStamp tick) {
            dispatched.add(attempt);
            return CrewOutcome.inProgress(tick.tick());
        }

        @Override
        public void standDown(ActorKey actor, TickStamp tick) {
        }
    }

    static CrewSystem crew(CrewActionPort port) {
        List<StationDescriptor> consoles = List.of(
                new StationDescriptor(new StationId(1L), SHIP, StationRoles.HELM, new BlockCell(0, 1, 0),
                        ControlSharing.EXCLUSIVE),
                new StationDescriptor(new StationId(2L), SHIP, StationRoles.ENGINEERING, new BlockCell(2, 1, 0),
                        ControlSharing.SHARED));
        return new CrewSystem(CrewPolicy.standard(), CrewRolePolicies.standard(), port,
                (actor, tick) -> new CrewView(actor.actor(), actor.ship(), true, consoles.stream()
                        .filter(console -> actor.holds(console.role())).toList(), List.of(), tick.tick()));
    }

    /**
     * A ship whose crew holds every kind of state at once: a held station order, damage-control work with a
     * connection and a component, work waiting out a retry, a deadline, and an actor disconnected.
     */
    static CrewSystem populated(Port port) {
        CrewSystem crew = crew(port);
        TickStamp start = new TickStamp(10L);
        crew.shipActive(SHIP, start);
        crew.enlist(SHIP, Set.of(StationRoles.HELM, StationRoles.TACTICAL), Set.of(), start).orElseThrow();
        crew.enlist(SHIP, Set.of(StationRoles.DAMAGE_CONTROL), Set.of(SPLICER), start).orElseThrow();
        var away = crew.enlist(SHIP, Set.of(StationRoles.ENGINEERING), Set.of(), start).orElseThrow();
        crew.post(SHIP, new CrewTaskReport("order:throttle", StationRoles.HELM, new CrewWork.StationOrder(
                StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                new CommandPayload.HelmThrottlePayload(-250, true)), CrewPriority.of(700, 400).dueBy(400L),
                Optional.empty(), CrewReachability.REACHABLE, 3L), start);
        crew.post(SHIP, new CrewTaskReport("dc:REPAIR_CONDUIT:1,2,3:p9:c4", StationRoles.DAMAGE_CONTROL,
                new CrewWork.DamageControl(DamageControlTaskKind.REPAIR_CONDUIT, new BlockCell(1, 2, 3),
                        Optional.of(new ConnectionId(9L)), Optional.of(new ComponentKey(4L)), Optional.of(SPLICER)),
                CrewPriority.of(1_000, 550), Optional.of(new BlockCell(1, 2, 3)), CrewReachability.UNKNOWN, 7L),
                start);
        crew.post(SHIP, new CrewTaskReport("order:scram", StationRoles.ENGINEERING, new CrewWork.StationOrder(
                StationCommandKinds.REACTOR_SCRAM, new CommandTarget.OnComponent(new ComponentKey(12L)),
                new CommandPayload.ReactorScramPayload()), CrewPriority.of(900, 900), Optional.empty(),
                CrewReachability.REACHABLE, 1L), start);
        crew.tick(start);
        TickStamp later = new TickStamp(11L);
        CrewAttempt first = port.dispatched.get(0);
        crew.report(first.actor(), first.sequence(), CrewOutcome.refused("RATE_LIMITED", true, 11L), later);
        crew.suspend(away.actor(), CrewActorState.DISCONNECTED, later);
        crew.tick(later);
        return crew;
    }

    static CrewShipSnapshot sample() {
        CrewSystem crew = populated(new Port());
        return crew.snapshotDirty(new TickStamp(12L)).get(0);
    }
}
