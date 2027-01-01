package dev.voidcraft.application.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.crew.CrewRolePolicies;
import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.crew.CrewTaskReport;
import dev.voidcraft.domain.repair.RepairTaskSource;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0112 D8: the crew tick over the real station pipeline — an order applied end to end, consoles appearing,
 * and a ship unloading, coming back and being retired.
 */
class CrewTickDriverTest {

    private static final RepairTaskSource NO_REPAIRS = new RepairTaskSource() {
        @Override
        public List<DamageControlTask> damageControlTasks(ShipKey ship) {
            return List.of();
        }

        @Override
        public long taskVersion(ShipKey ship) {
            return 0L;
        }
    };

    private static final class Bed {
        final CrewStationRig rig = new CrewStationRig();
        final CrewSystem crew;
        final CrewTickDriver driver;

        Bed() {
            KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
            CrewViews views = new CrewViews(rig.gateway, rig.world.directory(), ledger,
                    (record, context, now) -> Optional.empty());
            crew = new CrewSystem(CrewPolicy.standard(), CrewRolePolicies.standard(), rig.actions, views);
            driver = new CrewTickDriver(crew, rig.actions,
                    new DamageControlCrewFeed(ship -> Optional.empty(), ship -> Optional.empty(), NO_REPAIRS),
                    rig.world.directory());
            rig.world.lifecycle().addLifecycleListener(driver);
            rig.registry.addListener(driver);
            rig.gateway.useLeaseYield(rig.actions.over((station, claimant, claim, tick) -> false));
            crew.shipActive(rig.ship, rig.now());
        }

        void steps(int ticks) {
            for (int i = 0; i < ticks; i++) {
                driver.tick(rig.bus.drain(rig.now()), rig.now());
                rig.world.advanceTick();
            }
        }

        CrewTask order(String key, int permille) {
            crew.post(rig.ship, new CrewTaskReport(key, StationRoles.HELM, new CrewWork.StationOrder(
                    StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                    new CommandPayload.HelmThrottlePayload(permille, false)), CrewPriority.of(500, 500),
                    Optional.empty(), CrewReachability.REACHABLE, 1L), rig.now());
            return crew.taskBySource(rig.ship, key).orElseThrow();
        }

        Optional<CrewTask> ended(CrewTask task) {
            return crew.endedOf(rig.ship).stream().filter(done -> done.id().equals(task.id())).findFirst();
        }

        long appliedBy(ActorKey actor) {
            return rig.applied.stream().filter(command -> command.session().actor().equals(actor)).count();
        }
    }

    @Test
    @DisplayName("an order is carried out through the real station pipeline and completes only when it applied")
    void orderApplied() {
        Bed bed = new Bed();
        CrewActor helm = bed.crew.enlist(bed.rig.ship, Set.of(StationRoles.HELM), Set.of(), bed.rig.now())
                .orElseThrow();
        CrewTask task = bed.order("order:throttle", 450);
        bed.steps(1);
        assertEquals(CrewTaskState.EXECUTING, bed.crew.task(task.id()).orElseThrow().state(),
                "accepted is not applied: the order waits for the drain");
        bed.steps(2);
        CrewTask done = bed.ended(task).orElseThrow();
        assertEquals(CrewTaskState.COMPLETED, done.state());
        assertEquals(Optional.of(CrewReason.APPLIED), done.endReason());
        assertEquals(1L, bed.appliedBy(helm.actor()));
        assertEquals(450, ((CommandPayload.HelmThrottlePayload) bed.rig.applied.get(0).envelope().payload())
                .permille());
    }

    @Test
    @DisplayName("an actor with no console for its work waits, and a console bound later wakes it")
    void consoleBoundLaterWakesTheActor() {
        Bed bed = new Bed();
        bed.rig.gateway.unbindStation(bed.rig.helm.id(), bed.rig.now());
        bed.rig.gateway.unbindStation(bed.rig.helm2.id(), bed.rig.now());
        CrewActor helm = bed.crew.enlist(bed.rig.ship, Set.of(StationRoles.HELM), Set.of(), bed.rig.now())
                .orElseThrow();
        CrewTask task = bed.order("order:throttle", 300);
        bed.steps(5);
        assertEquals(CrewTaskState.OPEN, bed.crew.task(task.id()).orElseThrow().state());
        assertTrue(bed.crew.idleReason(helm.actor()).isPresent(), "and it says why it is idle");
        assertEquals(0L, bed.appliedBy(helm.actor()));

        bed.rig.gateway.bindPlacedStation(PlacedBlock.host(bed.rig.world.frameOf(bed.rig.ship).dimension(),
                new BlockCell(6, 8, 2)),
                StationRoles.HELM, ControlSharing.EXCLUSIVE, bed.rig.now());
        bed.steps(3);
        assertEquals(CrewTaskState.COMPLETED, bed.ended(task).orElseThrow().state());
        assertEquals(1L, bed.appliedBy(helm.actor()));
    }

    @Test
    @DisplayName("a ship that unloads keeps her crew and work, plans nothing, and picks it up when she returns")
    void unloadAndReturn() {
        Bed bed = new Bed();
        CrewActor helm = bed.crew.enlist(bed.rig.ship, Set.of(StationRoles.HELM), Set.of(), bed.rig.now())
                .orElseThrow();
        bed.rig.world.suspend(bed.rig.ship);
        CrewTask task = bed.order("order:throttle", 200);
        bed.steps(3);
        assertFalse(bed.crew.active(bed.rig.ship));
        assertEquals(CrewTaskState.OPEN, bed.crew.task(task.id()).orElseThrow().state(), "work kept, not attempted");
        assertEquals(1, bed.crew.actorsOf(bed.rig.ship).size());
        assertEquals(0, bed.rig.actions.seats(), "no seat is open on a ship that is not loaded");

        bed.rig.world.reload(bed.rig.ship);
        bed.rig.protocol.observe(bed.rig.world.handleOf(bed.rig.ship));
        bed.steps(4);
        assertTrue(bed.crew.active(bed.rig.ship));
        assertEquals(CrewTaskState.COMPLETED, bed.ended(task).orElseThrow().state());
        assertEquals(1L, bed.appliedBy(helm.actor()));
    }

    @Test
    @DisplayName("a retired ship's crew, work and seats are gone")
    void retired() {
        Bed bed = new Bed();
        bed.crew.enlist(bed.rig.ship, Set.of(StationRoles.HELM), Set.of(), bed.rig.now()).orElseThrow();
        bed.order("order:throttle", 200);
        bed.steps(1);
        ShipKey ship = bed.rig.ship;
        bed.rig.world.retire(ship);
        bed.steps(1);
        assertTrue(bed.crew.actorsOf(ship).isEmpty());
        assertTrue(bed.crew.tasksOf(ship).isEmpty());
        assertFalse(bed.crew.crewedShips().contains(ship));
        assertEquals(0, bed.rig.actions.seats());
    }
}
