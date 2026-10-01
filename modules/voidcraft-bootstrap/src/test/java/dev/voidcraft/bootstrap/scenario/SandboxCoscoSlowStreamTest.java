package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentJobExecutor;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyJob;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Her doors go on automatic, and her rooms hold air, when she is built slowly (Issue #279). On the owner's laptop her
 * 344 plans went in one a tick over 343 ticks, where in-process four go in a tick, and her damage
 * controllers then opened 2,175 of her 2,749 interior doors in 15,571 presses and gave up: the rest were
 * refused COMPONENT_UNAVAILABLE, in runs of neighbouring doors.
 *
 * <p>Here she is streamed one plan a tick ({@code voidcraft.scenario.buildMutationsPerTick} 4,096, a
 * compartment topology {@value #LAG_TICKS} ticks behind its worker), and half way through the stream the
 * server goes on ticking without the scenario until her compartment topology has caught up with the half
 * she has: a live stream waits like that whenever her next section's shipyard is not resident yet. Before
 * the arrival hold, that clean half-built topology was where her gas was first reconciled, and every room
 * enclosed after it was vacuum. Every interior door must still end on its automatic policy (shut, until
 * somebody walks up to it: ADR-0049 D8), and every room she has must hold air.
 */
@Tag("capital")
class SandboxCoscoSlowStreamTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0c2");

    /** The build budget that streams one plan a tick. */
    static final String ONE_PLAN_A_TICK = "4096";

    /** How many ticks a compartment topology job takes to come back. */
    static final int LAG_TICKS = 30;

    /** How many ticks into her stream the scenario is paused. */
    static final int PAUSE_AFTER_STREAM_TICKS = 150;

    /** The longest the pause may wait for her topology to catch up. */
    static final int PAUSE_LIMIT_TICKS = 3_000;

    @Test
    void herDoorsOpenAndHerRoomsHoldAirWhenSheIsBuiltSlowly() {
        CoscoSandbox.plan().join();
        String before = System.getProperty("voidcraft.scenario.buildMutationsPerTick");
        System.setProperty("voidcraft.scenario.buildMutationsPerTick", ONE_PLAN_A_TICK);
        try {
            buildSlowly();
        } finally {
            if (before == null) {
                System.clearProperty("voidcraft.scenario.buildMutationsPerTick");
            } else {
                System.setProperty("voidcraft.scenario.buildMutationsPerTick", before);
            }
        }
    }

    private void buildSlowly() {
        ScenarioHarness harness = new ScenarioHarness();
        harness.atmosphere.scheduler().setExecutor(new LaggingExecutor(LAG_TICKS));
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.of(CommandShips.COSCO.id())));
        ScenarioRun run = manager.active().orElseThrow();
        String fit = ScenarioShip.keyOf(CoscoSandbox.COSCO) + "-fit";
        int[] streamed = {0};
        harness.runUntil(manager, 60_000, () -> run.lifecycle().ended() || run.currentStep()
                .filter(step -> step.label().equals(fit) && ++streamed[0] >= PAUSE_AFTER_STREAM_TICKS)
                .isPresent());
        assertTrue(run.currentStep().filter(step -> step.label().equals(fit)).isPresent(),
                "paused in her stream: " + run.failure());
        var halfBuilt = run.context().ship(CoscoSandbox.COSCO).key();
        int paused = 0;
        while (!harness.systems.build().compartments(halfBuilt).current() && paused < PAUSE_LIMIT_TICKS) {
            harness.step(null);
            paused++;
        }
        for (int i = 0; i < 2 * LAG_TICKS; i++) {
            harness.step(null);
        }
        assertTrue(harness.systems.build().compartments(halfBuilt).current(),
                "her half-built topology caught up in the pause (" + paused + " ticks)");
        System.out.println("SLOWSTREAM paused " + paused + " ticks for a clean topology of her first half; "
                + harness.systems.build().compartments(halfBuilt));
        harness.runUntil(manager, 60_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript);
        System.out.println(stage.announcements().stream().filter(line -> line.contains("interior doors"))
                .findFirst().orElse("no door beat"));

        ScenarioContext ctx = run.context();
        ScenarioShip cosco = ctx.ship(CoscoSandbox.COSCO);
        var hull = CoscoSandbox.plan().join();
        List<dev.voidcraft.model.space.BlockCell> lockDoors = new ArrayList<>();
        for (var lock : hull.layout().airlocks()) {
            lock.outerDoor().forEach(cell -> lockDoors.add(cosco.local(cell)));
            lock.innerDoor().forEach(cell -> lockDoors.add(cosco.local(cell)));
        }
        int interior = 0;
        int automatic = 0;
        for (ComponentRecord door : new ScenarioReadouts(ctx.systems()).components(cosco.key(), AtmosphereTypes.DOOR)) {
            var c = door.placement().cell();
            var h = new dev.voidcraft.model.space.BlockCell(c.x() - cosco.hullOrigin().x(),
                    c.y() - cosco.hullOrigin().y(), c.z() - cosco.hullOrigin().z());
            if (lockDoors.contains(c) || hull.layout().hullDoors().stream().anyMatch(great -> great.contains(h))) {
                continue;
            }
            interior++;
            DoorExtension state = door.extension().map(DoorExtension.class::cast).orElseThrow();
            automatic += state.controlMode() == DoorControlMode.AUTOMATIC ? 1 : 0;
        }
        assertTrue(interior > 2_000, interior + " interior doors");
        var statuses = harness.atmosphereDriver.gas().orElseThrow().statuses(cosco.key());
        long airless = statuses.values().stream().filter(status -> status.pressurePascals() < 95_000.0).count();
        System.out.println("SLOWSTREAM " + statuses.size() + " compartments, " + airless + " below 95 kPa; "
                + automatic + " of " + interior + " interior doors automatic");
        assertEquals(0L, airless, "every room she has holds air");
        assertEquals(interior, automatic, "every interior door is automatic behind a slow worker\n"
                + stage.announcements().stream().filter(line -> line.contains("doors")).toList());
        manager.stop();
    }

    /** Runs each job at once but hands it back only after a number of drains: a worker that is behind. */
    private static final class LaggingExecutor implements CompartmentJobExecutor {
        private final int lag;
        private final ArrayDeque<Object[]> held = new ArrayDeque<>();
        private long drains;

        LaggingExecutor(int lag) {
            this.lag = lag;
        }

        @Override
        public boolean submit(CompartmentTopologyJob job) {
            job.run();
            held.add(new Object[] {job, drains + lag});
            return true;
        }

        @Override
        public List<CompartmentTopologyJob> drainCompleted() {
            drains++;
            List<CompartmentTopologyJob> done = new ArrayList<>();
            while (!held.isEmpty() && (long) held.peek()[1] <= drains) {
                done.add((CompartmentTopologyJob) held.poll()[0]);
            }
            return done;
        }
    }
}
