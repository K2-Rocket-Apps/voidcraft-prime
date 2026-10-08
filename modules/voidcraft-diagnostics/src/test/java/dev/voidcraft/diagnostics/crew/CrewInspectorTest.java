package dev.voidcraft.diagnostics.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.crew.CrewActionPort;
import dev.voidcraft.domain.crew.CrewRolePolicies;
import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.crew.CrewTaskReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.crew.CrewWork;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0112 D9: the inspector explains selection, rejection, reservation, result, retry and idleness. */
class CrewInspectorTest {

    private static final ShipKey SHIP = new ShipKey(5L);
    private static final StationDescriptor HELM = new StationDescriptor(new StationId(1L), SHIP, StationRoles.HELM,
            new BlockCell(0, 1, 0), ControlSharing.EXCLUSIVE);

    private static final class Port implements CrewActionPort {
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

    private static CrewSystem crew(Port port) {
        return new CrewSystem(CrewPolicy.standard(), CrewRolePolicies.standard(), port,
                (actor, tick) -> new CrewView(actor.actor(), actor.ship(), true,
                        actor.holds(StationRoles.HELM) ? List.of(HELM) : List.of(), List.of(), tick.tick()));
    }

    private static void throttle(CrewSystem crew, String key, int urgency, long tick) {
        crew.post(SHIP, new CrewTaskReport(key, StationRoles.HELM, new CrewWork.StationOrder(
                StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                new CommandPayload.HelmThrottlePayload(urgency, false)), CrewPriority.of(urgency, 300).dueBy(900L),
                Optional.empty(), CrewReachability.REACHABLE, 1L), new TickStamp(tick));
    }

    private static boolean has(List<String> lines, String... fragments) {
        return lines.stream().anyMatch(line -> {
            for (String fragment : fragments) {
                if (!line.contains(fragment)) {
                    return false;
                }
            }
            return true;
        });
    }

    @Test
    @DisplayName("one screen says who holds what, what each waits on, why the rest is idle, and what was decided")
    void explains() {
        Port port = new Port();
        CrewSystem crew = crew(port);
        crew.shipActive(SHIP, new TickStamp(1L));
        CrewActor helm = crew.enlist(SHIP, Set.of(StationRoles.HELM), Set.of(), new TickStamp(1L)).orElseThrow();
        CrewActor science = crew.enlist(SHIP, Set.of(StationRoles.SCIENCE), Set.of(), new TickStamp(1L))
                .orElseThrow();
        throttle(crew, "order:a", 800, 1L);
        throttle(crew, "order:b", 200, 1L);
        crew.tick(new TickStamp(1L));
        CrewInspector inspector = new CrewInspector(crew);

        List<String> held = inspector.inspect(SHIP, new TickStamp(2L));
        assertTrue(held.get(0).startsWith("crew ship#5 ACTIVE: actors=2 active=2 tasks=2 open=1 held=1"), held.get(0));
        assertTrue(has(held, "actor " + helm.actor().value(), "holds task#1", "awaiting #1"), String.join("\n", held));
        assertTrue(has(held, "actor " + science.actor().value(), "idle: NO_TASKS"), String.join("\n", held));
        assertTrue(has(held, "task task#1 EXECUTING helm", "due=t900", "by " + helm.actor().value()));
        assertTrue(has(held, "task task#2 OPEN helm", "score="));
        assertTrue(has(held, "> t1 SELECTED", "task#1"), "the selection is journalled with its score");
        assertTrue(has(held, "> t1 DISPATCHED", "task#1"));

        CrewAttempt first = port.dispatched.get(0);
        crew.report(first.actor(), first.sequence(), CrewOutcome.refused("RATE_LIMITED", true, 2L), new TickStamp(2L));
        List<String> retry = inspector.inspect(SHIP, new TickStamp(2L));
        assertTrue(has(retry, "task task#1 WAITING_RETRY", "att=1", "last=REFUSED RATE_LIMITED"),
                String.join("\n", retry));
        assertTrue(has(retry, "RETRY", "task#1") || has(retry, "REFUSED", "task#1"), String.join("\n", retry));

        crew.tick(new TickStamp(3L));
        CrewAttempt second = port.dispatched.get(port.dispatched.size() - 1);
        crew.report(second.actor(), second.sequence(), CrewOutcome.applied(4L), new TickStamp(4L));
        List<String> done = inspector.inspect(SHIP, new TickStamp(4L));
        assertTrue(has(done, "ended task#2 COMPLETED APPLIED"), String.join("\n", done));
        assertTrue(has(done, "applied=1"));
    }

    @Test
    @DisplayName("every list is capped and says how much it left out")
    void capped() {
        CrewSystem crew = crew(new Port());
        crew.shipActive(SHIP, new TickStamp(1L));
        for (int index = 0; index < CrewInspector.MAX_TASK_LINES + 6; index++) {
            throttle(crew, "order:" + index, 100 + index, 1L);
        }
        List<String> lines = new CrewInspector(crew).inspect(SHIP, new TickStamp(1L));
        assertTrue(lines.contains("  (6 more tasks not listed)"), String.join("\n", lines));
        assertEquals(CrewInspector.MAX_TASK_LINES, lines.stream().filter(line -> line.startsWith("  task ")).count());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("  journal (last " + CrewInspector.MAX_JOURNAL_LINES
                + " of ")));
        assertEquals(CrewInspector.MAX_JOURNAL_LINES, lines.stream().filter(line -> line.startsWith("  > ")).count());
    }

    @Test
    @DisplayName("an inactive ship says so, and inspecting changes nothing")
    void readOnly() {
        Port port = new Port();
        CrewSystem crew = crew(port);
        crew.enlist(SHIP, Set.of(StationRoles.HELM), Set.of(), new TickStamp(1L)).orElseThrow();
        throttle(crew, "order:a", 500, 1L);
        CrewInspector inspector = new CrewInspector(crew);
        List<String> first = inspector.inspect(SHIP, new TickStamp(1L));
        assertTrue(first.get(0).contains("INACTIVE"));
        assertEquals(first, inspector.inspect(SHIP, new TickStamp(1L)));
        assertTrue(port.dispatched.isEmpty());
    }
}
