package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.crew.CrewActionPort;
import dev.voidcraft.domain.crew.CrewRolePolicies;
import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code crew <ship> ...} and {@code inspect crew} drive the crew framework only through its own operations. */
class DevCrewTest {

    private static final ShipKey SHIP = new ShipKey(444L);
    private static final TickStamp TICK = new TickStamp(10L);

    private static CrewSystem crew() {
        return new CrewSystem(CrewPolicy.standard(), CrewRolePolicies.standard(), CrewActionPort.NONE,
                (actor, tick) -> CrewView.unloaded(actor.actor(), actor.ship(), tick.tick()));
    }

    @Test
    @DisplayName("enlist, order, cancel and dismiss each map to one crew operation")
    void verbs() {
        CrewSystem crew = crew();
        String enlisted = DevCrew.run(crew, SHIP, "enlist helm,damage_control voidcraft:conduit_splicer", TICK);
        assertTrue(enlisted.startsWith("enlisted actor " + (CrewSystem.ACTOR_BASE + 1L) + " as [helm, damage_control]"),
                enlisted);
        CrewActor actor = crew.actorsOf(SHIP).get(0);
        assertEquals(Set.of(StationRoles.HELM, StationRoles.DAMAGE_CONTROL), actor.roles());
        assertEquals(Set.of(RepairTools.CONDUIT_SPLICER), actor.equipment());

        assertTrue(DevCrew.run(crew, SHIP, "order throttle 45", TICK).startsWith("POSTED task#1"));
        CrewTask task = crew.tasksOf(SHIP).get(0);
        assertEquals(CrewTaskState.OPEN, task.state());
        CommandPayload.HelmThrottlePayload payload = (CommandPayload.HelmThrottlePayload)
                ((CrewWork.StationOrder) task.work()).payload();
        assertEquals(450, payload.permille(), "percent to permille");
        assertTrue(DevCrew.run(crew, SHIP, "order throttle 45", TICK).startsWith("UNCHANGED"),
                "the same order again changes nothing");

        long id = actor.actor().value();
        assertEquals("suspended " + id, DevCrew.run(crew, SHIP, "suspend " + id, TICK));
        assertEquals(CrewActorState.SUSPENDED, crew.actor(actor.actor()).orElseThrow().state());
        assertEquals("resumed " + id, DevCrew.run(crew, SHIP, "resume " + id, TICK));

        List<String> lines = DevCrew.inspect(crew, SHIP, TICK);
        assertTrue(lines.stream().anyMatch(line -> line.contains("dev:helm-throttle")), lines.toString());

        assertEquals("cancelled task#1", DevCrew.run(crew, SHIP, "cancel 1", TICK));
        assertEquals("no live task task#1 on " + SHIP, DevCrew.run(crew, SHIP, "cancel 1", TICK));
        assertEquals("dismissed " + id, DevCrew.run(crew, SHIP, "dismiss " + id, TICK));
        assertTrue(crew.actorsOf(SHIP).isEmpty());
    }

    @Test
    @DisplayName("a malformed request is refused by name and changes nothing")
    void refusals() {
        CrewSystem crew = crew();
        for (String bad : List.of("", "fly", "enlist", "enlist pilot", "enlist helm splicer", "order throttle 101",
                "order throttle -1", "order warp 5", "cancel x", "cancel 0", "dismiss -3", "resume", "enlist ,",
                "enlist , voidcraft:conduit_splicer")) {
            assertThrows(DevCommandException.class, () -> DevCrew.run(crew, SHIP, bad, TICK), bad);
        }
        assertTrue(crew.actorsOf(SHIP).isEmpty());
        assertTrue(crew.tasksOf(SHIP).isEmpty());
        assertTrue(DevCrew.run(crew, SHIP, "dismiss 5", TICK).startsWith("no crew actor 5"));
    }

    @Test
    @DisplayName("every verb is scoped to the ship it names: another ship's actor or task is not reached")
    void scopedToTheNamedShip() {
        CrewSystem crew = crew();
        ShipKey other = new ShipKey(445L);
        DevCrew.run(crew, SHIP, "enlist helm", TICK);
        DevCrew.run(crew, SHIP, "order throttle 30", TICK);
        long id = crew.actorsOf(SHIP).get(0).actor().value();
        for (String verb : List.of("suspend", "resume", "dismiss")) {
            assertEquals("no crew actor " + id + " aboard in that state", DevCrew.run(crew, other, verb + " " + id,
                    TICK), verb);
        }
        assertEquals("no live task task#1 on " + other, DevCrew.run(crew, other, "cancel 1", TICK));
        assertEquals(CrewActorState.ACTIVE, crew.actorsOf(SHIP).get(0).state(), "her actor is untouched");
        assertEquals(CrewTaskState.OPEN, crew.tasksOf(SHIP).get(0).state(), "and so is her task");
    }
}
