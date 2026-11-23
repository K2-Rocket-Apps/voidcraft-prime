package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.crew.CrewTaskReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #44's in-process acceptance on the sandbox <i>Endeavour</i>, composed as {@code VoidcraftBootstrap}
 * composes it: a crew actor carries out a Helm order through the station pipeline, a player who holds the Helm
 * keeps it off the console until they let go, and a damage-control actor repairs the work orders a hit leaves
 * through the repair system — none of them by touching the state they change.
 */
class CrewFrameworkIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c044");

    private static final class Bed {
        final ScenarioHarness harness = new ScenarioHarness();
        final ScenarioManager manager;
        final ScenarioShip endeavour;
        final ShipKey ship;
        final ScenarioReadouts read;

        Bed() {
            FakeScenarioStage stage = new FakeScenarioStage(harness.world);
            manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()), harness.systems,
                    stage);
            harness.step(null);
            manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                    .withShip(CommandShips.ENDEAVOUR.id()));
            ScenarioRun run = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), String.valueOf(run.failure()));
            endeavour = run.context().ship(SandboxScenario.ENDEAVOUR);
            ship = endeavour.key();
            read = new ScenarioReadouts(run.context().systems());
        }

        void run(int ticks) {
            harness.runUntil(manager, ticks, () -> false);
        }

        CrewTask order(String key, int permille) {
            harness.crew.post(ship, new CrewTaskReport(key, StationRoles.HELM, new CrewWork.StationOrder(
                    StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                    new CommandPayload.HelmThrottlePayload(permille, false)), CrewPriority.of(800, 500),
                    Optional.empty(), CrewReachability.REACHABLE, harness.tick().tick()), harness.tick());
            return harness.crew.taskBySource(ship, key).orElseThrow();
        }

        Optional<CrewTask> ended(CrewTask task) {
            return harness.crew.endedOf(ship).stream().filter(done -> done.id().equals(task.id())).findFirst();
        }

        int throttle() {
            return harness.helm.throttleOf(ship).permille();
        }
    }

    @Test
    @DisplayName("a crew helmsman sets her throttle through the pipeline, and waits while a player holds the Helm")
    void aCrewHelmsmanAndAPlayer() {
        Bed bed = new Bed();
        CrewActor helmsman = bed.harness.crew.enlist(bed.ship, Set.of(StationRoles.HELM), Set.of(),
                bed.harness.tick()).orElseThrow();
        assertFalse(bed.harness.crew.active(bed.ship), "a newly crewed ship is planned from the next crew tick");
        bed.run(1);
        assertTrue(bed.harness.crew.active(bed.ship), "her crew is active once the tick has seen her loaded");

        CrewTask first = bed.order("dev:helm-throttle", 450);
        bed.run(5);
        CrewTask done = bed.ended(first).orElseThrow(() -> new AssertionError(bed.harness.crew.journal(bed.ship)
                .toString()));
        assertEquals(CrewTaskState.COMPLETED, done.state());
        assertEquals(Optional.of(CrewReason.APPLIED), done.endReason());
        assertEquals(450, bed.throttle(), "the lever moved through the Helm's own handler");

        SessionKey player = PlayerSeats.sit(bed.harness, bed.ship, StationRoles.HELM, new ActorKey(9_201L), 9_201L);
        assertTrue(bed.harness.stationGateway.acquire(player, bed.harness.tick()).isAvailable(),
                "a player takes the Helm whatever the crew is doing");
        CrewTask second = bed.order("dev:helm-throttle-2", 900);
        bed.run(10);
        assertEquals(450, bed.throttle(), "the crew never moved the lever under the player's hand");
        CrewTask waiting = bed.harness.crew.task(second.id()).orElseThrow();
        assertEquals(CrewTaskState.WAITING_RETRY, waiting.state(), waiting.toString());
        assertEquals("NO_CONTROL_LEASE", waiting.lastOutcome().orElseThrow().fault(),
                "the crew was told what the pipeline tells a player without the lease");
        for (var helm : bed.harness.stations.stationsOf(bed.ship, StationRoles.HELM)) {
            assertTrue(bed.harness.stationGateway.leasesAt(helm.id()).stream()
                    .noneMatch(lease -> lease.actor().equals(helmsman.actor())),
                    "the crew holds no Helm lease while the player does");
        }

        bed.harness.stationGateway.release(player, bed.harness.tick());
        bed.run(30);
        assertEquals(CrewTaskState.COMPLETED, bed.ended(second).orElseThrow(() -> new AssertionError(
                bed.harness.crew.journal(bed.ship).toString())).state(), "it is carried out once the Helm is free");
        assertEquals(900, bed.throttle());
        bed.manager.stop();
    }

    @Test
    @DisplayName("a damage-control actor repairs a hit's work orders through the repair system")
    void damageControlRepairsAHit() {
        Bed bed = new Bed();
        ShipHandle handle = bed.endeavour.handle(bed.harness.world.directory()).orElseThrow();
        CrewActor controller = bed.harness.crew.enlist(bed.ship, Set.of(StationRoles.DAMAGE_CONTROL),
                Set.of(RepairTools.HULL_SEALER, RepairTools.CONDUIT_SPLICER, RepairTools.COMPONENT_KIT,
                        RepairTools.CONSOLE_KIT, RepairTools.COOLANT_PATCH, RepairTools.FIRE_SUPPRESSION),
                bed.harness.tick()).orElseThrow();
        // The roster is the bodyless crew's repair access: the checks a body answers (a hand, reach) and its
        // locker. Everything RepairSystem decides still applies.
        bed.harness.roster.enlist(controller.actor(), bed.ship);

        blast(bed, handle, new BlockCell(0, 5, 6));
        bed.run(5);
        List<RepairTask> owed = bed.harness.repairs.tasks(handle);
        assertFalse(owed.isEmpty(), "the hit left work orders");
        assertTrue(bed.harness.crew.tasksOf(bed.ship).stream().anyMatch(task -> task.work()
                instanceof CrewWork.DamageControl), "and the feed put them on her crew's board: "
                + bed.harness.crew.tasksOf(bed.ship));

        int rounds = 0;
        while (rounds++ < 300) {
            List<RepairTask> open = bed.harness.repairs.tasks(handle);
            boolean fires = bed.harness.hazards.last(bed.ship).map(view -> !view.hazards().isEmpty()).orElse(false);
            if (open.isEmpty() && !fires) {
                break;
            }
            for (RepairTask task : open) {
                for (var material : task.recipe().materials()) {
                    if (bed.harness.roster.held(controller.actor(), material.type()) < material.count()) {
                        bed.harness.roster.stock(controller.actor(), material.type(), material.count());
                    }
                }
            }
            bed.run(10);
        }
        assertTrue(bed.harness.repairs.tasks(handle).isEmpty(), "every work order completed: "
                + bed.harness.repairs.tasks(handle) + "\n" + bed.harness.crew.journal(bed.ship));
        assertTrue(bed.harness.roster.consumed() > 0, "the crew's locker paid for it");
        assertTrue(bed.harness.crew.endedOf(bed.ship).stream().anyMatch(task -> task.work()
                        instanceof CrewWork.DamageControl && task.state() == CrewTaskState.COMPLETED),
                "and the crew's board records the work done: " + bed.harness.crew.endedOf(bed.ship));
        bed.manager.stop();
    }

    private static void blast(Bed bed, ShipHandle handle, BlockCell blueprint) {
        WorldPoint impact = bed.read.world(bed.endeavour, bed.endeavour.local(blueprint)).orElseThrow();
        long frame = bed.harness.damageDriver.boundFrameVersion(handle).orElseThrow();
        DamageRequest request = new DamageRequest(handle, frame, impact, impact, Optional.empty(), 6_000, 500,
                DamageKind.SECONDARY_BLAST, DamageIngress.PRIMARY, 1, 0, "test:issue-44",
                bed.harness.damageDriver.state().mintRequestSequence(handle.ship()),
                Optional.of(DamageProvenance.automation(ActorKeys.fromUuid(PLAYER), handle.ship())));
        assertTrue(bed.harness.damageDriver.submit(DamageOrigin.SERVER, request).isAvailable());
        bed.harness.step(null);
    }
}
