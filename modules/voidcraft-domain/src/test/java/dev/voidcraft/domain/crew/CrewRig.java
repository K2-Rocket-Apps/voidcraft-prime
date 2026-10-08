package dev.voidcraft.domain.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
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
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * A crew framework over a scripted action port and a fixed view: every dispatch is recorded and answered by a
 * test-chosen function, every stand-down is counted.
 */
final class CrewRig {

    static final ShipKey SHIP = new ShipKey(41L);
    static final RepairToolId SPLICER = new RepairToolId("voidcraft", "conduit_splicer");

    final List<CrewAttempt> dispatched = new ArrayList<>();
    final List<ActorKey> stoodDown = new ArrayList<>();
    final Set<ShipKey> unloaded = new HashSet<>();
    final List<StationDescriptor> stations = new ArrayList<>(List.of(
            station(1L, StationRoles.HELM), station(2L, StationRoles.TACTICAL),
            station(3L, StationRoles.DAMAGE_CONTROL), station(4L, StationRoles.ENGINEERING)));
    Function<CrewAttempt, CrewOutcome> answer = attempt -> CrewOutcome.applied(attempt.issuedTick());
    final CrewSystem crew;
    long now;

    CrewRig() {
        this(CrewPolicy.standard());
    }

    CrewRig(CrewPolicy policy) {
        CrewActionPort port = new CrewActionPort() {
            @Override
            public CrewOutcome dispatch(CrewAttempt attempt, TickStamp tick) {
                dispatched.add(attempt);
                return answer.apply(attempt);
            }

            @Override
            public void standDown(ActorKey actor, TickStamp tick) {
                stoodDown.add(actor);
            }
        };
        CrewViewPort views = (actor, tick) -> unloaded.contains(actor.ship())
                ? CrewView.unloaded(actor.actor(), actor.ship(), tick.tick())
                : new CrewView(actor.actor(), actor.ship(), true, stations.stream()
                        .filter(station -> station.ship().equals(actor.ship()) && actor.holds(station.role()))
                        .toList(), List.of(), tick.tick());
        crew = new CrewSystem(policy, CrewRolePolicies.standard(), port, views);
        crew.shipActive(SHIP, tick());
    }

    static StationDescriptor station(long id, StationRole role) {
        return new StationDescriptor(new StationId(id), SHIP, role, new BlockCell((int) id, 64, 0),
                ControlSharing.EXCLUSIVE);
    }

    TickStamp tick() {
        return new TickStamp(now);
    }

    /** Advances one tick and runs the scheduler. */
    void step() {
        now++;
        crew.tick(tick());
    }

    void steps(int count) {
        for (int index = 0; index < count; index++) {
            step();
        }
    }

    CrewActor enlist(StationRole... roles) {
        return crew.enlist(SHIP, Set.of(roles), Set.of(), tick()).orElseThrow();
    }

    CrewActor enlistWith(RepairToolId tool, StationRole... roles) {
        return crew.enlist(SHIP, Set.of(roles), Set.of(tool), tick()).orElseThrow();
    }

    static CrewTaskReport throttle(String key, int permille, int urgency) {
        return throttle(key, permille, CrewPriority.of(urgency, 0));
    }

    static CrewTaskReport throttle(String key, int permille, CrewPriority priority) {
        return new CrewTaskReport(key, StationRoles.HELM, new CrewWork.StationOrder(
                StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                new CommandPayload.HelmThrottlePayload(permille, false)), priority,
                Optional.empty(), CrewReachability.REACHABLE, 1L);
    }

    static CrewTaskReport conduit(String key, int x, int urgency, Optional<RepairToolId> tool,
            CrewReachability reachability) {
        BlockCell cell = new BlockCell(x, 64, 3);
        return new CrewTaskReport(key, StationRoles.DAMAGE_CONTROL, new CrewWork.DamageControl(
                DamageControlTaskKind.REPAIR_CONDUIT, cell, Optional.empty(), Optional.empty(), tool),
                CrewPriority.of(urgency, 500), Optional.of(cell), reachability, 1L);
    }

    dev.voidcraft.model.crew.CrewTaskId post(CrewTaskReport report) {
        return crew.post(SHIP, report, tick()).task().orElseThrow();
    }

    /** The throttle each dispatch set, in order. */
    List<Integer> throttles() {
        List<Integer> settings = new ArrayList<>();
        for (CrewAttempt attempt : dispatched) {
            var command = (dev.voidcraft.model.crew.CrewAction.IssueCommand) attempt.action();
            settings.add(((CommandPayload.HelmThrottlePayload) command.payload()).permille());
        }
        return settings;
    }
}
