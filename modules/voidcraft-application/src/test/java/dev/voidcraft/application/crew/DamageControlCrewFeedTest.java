package dev.voidcraft.application.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.crew.CrewActionPort;
import dev.voidcraft.domain.crew.CrewRolePolicies;
import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.repair.RepairTaskSource;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskAccessibility;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.crew.CrewAction;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0112 D6: damage-control work reaches the crew board exactly as its owning systems list it, is updated in
 * place, leaves when they stop listing it, and nothing on the crew side completes it.
 */
class DamageControlCrewFeedTest {

    private static final ShipKey SHIP = new ShipKey(7L);
    private static final RepairToolId SPLICER = new RepairToolId("voidcraft", "conduit_splicer");
    private static final BlockCell CELL = new BlockCell(3, 8, 4);

    /** The repair system's work orders for one ship, as {@link RepairTaskSource} reports them. */
    private static final class Repairs implements RepairTaskSource {
        List<DamageControlTask> tasks = new ArrayList<>();
        long version;
        int reads;

        @Override
        public List<DamageControlTask> damageControlTasks(ShipKey ship) {
            reads++;
            return List.copyOf(tasks);
        }

        @Override
        public long taskVersion(ShipKey ship) {
            return version;
        }
    }

    private static final RepairToolId WELDER = new RepairToolId("voidcraft", "hull_welder");

    private static DamageControlTask conduit(double severity, DamageControlTaskAccessibility access) {
        return conduit(severity, access, SPLICER);
    }

    private static DamageControlTask conduit(double severity, DamageControlTaskAccessibility access,
            RepairToolId tool) {
        return new DamageControlTask(DamageControlTaskKind.REPAIR_CONDUIT, CELL, Optional.empty(), Optional.empty(),
                severity, new DamageControlTaskContext("damage:plan-9", List.of("repair:conduit"),
                        List.of("physical:reach"), List.of(tool.toString()), access, "repair"));
    }

    private static final class Port implements CrewActionPort {
        final List<CrewAttempt> dispatched = new ArrayList<>();
        final List<ActorKey> stoodDown = new ArrayList<>();

        @Override
        public CrewOutcome dispatch(CrewAttempt attempt, TickStamp tick) {
            dispatched.add(attempt);
            return CrewOutcome.inProgress(tick.tick());
        }

        @Override
        public void standDown(ActorKey actor, TickStamp tick) {
            stoodDown.add(actor);
        }
    }

    private static CrewSystem crew(Port port) {
        return new CrewSystem(CrewPolicy.standard(), CrewRolePolicies.standard(), port,
                (actor, tick) -> new CrewView(actor.actor(), actor.ship(), true, List.of(), List.of(), tick.tick()));
    }

    @Test
    @DisplayName("a repair work order is posted, updated in place and withdrawn as its source lists it")
    void createUpdateResolve() {
        Repairs repairs = new Repairs();
        DamageControlCrewFeed feed = new DamageControlCrewFeed(ship -> Optional.empty(), ship -> Optional.empty(),
                repairs);
        CrewSystem crew = crew(new Port());
        crew.shipActive(SHIP, new TickStamp(1L));

        repairs.tasks = List.of(conduit(1.0, DamageControlTaskAccessibility.ACCESSIBLE));
        repairs.version = 1L;
        assertEquals(1, feed.sync(crew, SHIP, new TickStamp(1L)));
        CrewTask posted = crew.taskBySource(SHIP, "dc:REPAIR_CONDUIT:3,8,4").orElseThrow();
        assertEquals(StationRoles.DAMAGE_CONTROL, posted.role());
        assertEquals(Optional.of(SPLICER), ((CrewWork.DamageControl) posted.work()).tool());
        assertEquals(Optional.of(CELL), posted.location());
        assertEquals(CrewReachability.REACHABLE, posted.reachability());
        assertEquals(1_000, posted.priority().urgency());
        assertEquals(550, posted.priority().consequence());

        int reads = repairs.reads;
        repairs.tasks = List.of();
        assertEquals(0, feed.sync(crew, SHIP, new TickStamp(2L)), "nothing moved: nothing is re-read");
        assertEquals(reads, repairs.reads, "change-driven: the version is the only thing read");

        repairs.tasks = List.of(conduit(0.53, DamageControlTaskAccessibility.ACCESSIBLE));
        repairs.version = 2L;
        assertEquals(1, feed.sync(crew, SHIP, new TickStamp(3L)));
        CrewTask updated = crew.taskBySource(SHIP, "dc:REPAIR_CONDUIT:3,8,4").orElseThrow();
        assertEquals(posted.id(), updated.id(), "the same work is the same task");
        assertEquals(posted.revision(), updated.revision(), "a new severity re-scores the same repair");
        assertEquals(500, updated.priority().urgency(), "urgency is posted in bands of 100");
        assertEquals(2L, updated.sourceVersion());

        repairs.tasks = List.of(conduit(0.48, DamageControlTaskAccessibility.ACCESSIBLE));
        repairs.version = 3L;
        feed.sync(crew, SHIP, new TickStamp(4L));
        assertEquals(500, crew.taskBySource(SHIP, "dc:REPAIR_CONDUIT:3,8,4").orElseThrow().priority().urgency(),
                "a severity that moves inside its band changes no priority");

        repairs.tasks = List.of();
        repairs.version = 4L;
        assertEquals(1, feed.sync(crew, SHIP, new TickStamp(5L)));
        assertTrue(crew.taskBySource(SHIP, "dc:REPAIR_CONDUIT:3,8,4").isEmpty());
        CrewTask ended = crew.endedOf(SHIP).get(crew.endedOf(SHIP).size() - 1);
        assertEquals(posted.id(), ended.id());
        assertEquals(CrewTaskState.CANCELLED, ended.state());
        assertEquals(Optional.of(CrewReason.SOURCE_WITHDRAWN), ended.endReason());
    }

    @Test
    @DisplayName("work whose prerequisite changed in flight is stood down and its answer is stale; blocked work is"
            + " parked until it clears")
    void stalePrerequisite() {
        Repairs repairs = new Repairs();
        DamageControlCrewFeed feed = new DamageControlCrewFeed(ship -> Optional.empty(), ship -> Optional.empty(),
                repairs);
        Port port = new Port();
        CrewSystem crew = crew(port);
        crew.shipActive(SHIP, new TickStamp(1L));
        CrewActor chief = crew.enlist(SHIP, Set.of(StationRoles.DAMAGE_CONTROL), Set.of(SPLICER), new TickStamp(1L))
                .orElseThrow();
        repairs.tasks = List.of(conduit(1.0, DamageControlTaskAccessibility.ACCESSIBLE));
        repairs.version = 1L;
        feed.sync(crew, SHIP, new TickStamp(1L));
        crew.tick(new TickStamp(1L));
        assertEquals(1, port.dispatched.size());
        CrewAttempt first = port.dispatched.get(0);
        assertEquals(new CrewAction.StartRepair(CELL, SPLICER), first.action(),
                "the physical repair a player's tool would start, never a completion");

        // The recipe now needs a welder: the repair in flight is for work that no longer exists.
        repairs.tasks = List.of(conduit(1.0, DamageControlTaskAccessibility.ACCESSIBLE, WELDER));
        repairs.version = 2L;
        feed.sync(crew, SHIP, new TickStamp(2L));
        crew.report(chief.actor(), first.sequence(), CrewOutcome.inProgress(2L), new TickStamp(2L));
        assertTrue(port.stoodDown.contains(chief.actor()), "the repair against the old work is stopped");
        assertTrue(crew.journal(SHIP).stream().anyMatch(decision -> decision.reason() == CrewReason.STALE_RESULT));
        assertFalse(crew.report(chief.actor(), first.sequence(), CrewOutcome.applied(3L), new TickStamp(3L)),
                "and a late completion for it is not an answer to anything");
        CrewTask task = crew.taskBySource(SHIP, "dc:REPAIR_CONDUIT:3,8,4").orElseThrow();
        assertEquals(CrewTaskState.OPEN, task.state(), "the answer was for the work as it was; it completes nothing");
        crew.tick(new TickStamp(4L));
        assertEquals(1, port.dispatched.size(), "the chief carries no welder");
        assertEquals(Optional.of(CrewReason.NO_ELIGIBLE_TASK), crew.idleReason(chief.actor()));

        repairs.tasks = List.of(conduit(1.0, DamageControlTaskAccessibility.BLOCKED));
        repairs.version = 3L;
        feed.sync(crew, SHIP, new TickStamp(5L));
        crew.nudge(SHIP);
        crew.tick(new TickStamp(5L));
        assertEquals(1, port.dispatched.size(), "blocked work is not attempted");
        assertTrue(crew.journal(SHIP).stream().anyMatch(decision -> decision.reason() == CrewReason.UNREACHABLE),
                "and the idle chief says why: " + crew.journal(SHIP));

        repairs.tasks = List.of(conduit(1.0, DamageControlTaskAccessibility.ACCESSIBLE));
        repairs.version = 4L;
        feed.sync(crew, SHIP, new TickStamp(6L));
        crew.tick(new TickStamp(6L));
        assertEquals(2, port.dispatched.size(), "and taken up again once it clears");
    }

    @Test
    @DisplayName("only repair work orders carry a tool; a cut equipment name names none")
    void toolsComeOnlyFromRepairOrders() {
        DamageControlTask breach = new DamageControlTask(DamageControlTaskKind.SEAL_BREACH, CELL, Optional.empty(),
                Optional.empty(), 0.8, new DamageControlTaskContext("breach", List.of(), List.of(),
                        List.of(SPLICER.toString()), DamageControlTaskAccessibility.UNKNOWN, "seal"));
        var report = DamageControlCrewFeed.reportOf(breach, false, 4L);
        assertEquals(Optional.empty(), ((CrewWork.DamageControl) report.work()).tool(),
                "a decompression task's equipment is advice, not a crew action");
        assertEquals(CrewReachability.UNKNOWN, report.reachability());
        assertEquals(950, report.priority().consequence());

        DamageControlTask cut = new DamageControlTask(DamageControlTaskKind.REPAIR_HULL, CELL, Optional.empty(),
                Optional.empty(), 1.0, new DamageControlTaskContext("x", List.of(), List.of(),
                        List.of(DamageControlTaskContext.fit("voidcraft:an_extremely_long_tool_name")),
                        DamageControlTaskAccessibility.ACCESSIBLE, "repair"));
        assertEquals(Optional.empty(), ((CrewWork.DamageControl) DamageControlCrewFeed.reportOf(cut, true, 1L)
                .work()).tool(), "a truncated tool name is not guessed at");
    }
}
