package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.model.space.WorldPoint;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * What an idle USS Cosco costs the server a tick (Issue #279): {@code scenario sandbox ship cosco} built
 * in-process to RUNNING, then every stage of the tick timed for {@value #TIMED} idle ticks, nobody at a
 * console and nothing flying. Each stage's per-tick milliseconds and the whole tick's go to
 * {@code build/reports/cosco/tick-cost.csv} and the test output.
 *
 * <p>These are the Voidcraft systems' own costs on the fake Ship API adapter: the adapter's stages
 * ({@code P0 reconcileLifecycle}, {@code fake physics}, {@code fake recentre}) are listed but are not
 * Valkyrien Skies' costs, and the host is whatever runs the suite.
 */
@Tag("capital")
class CoscoTickCostTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0c1");

    /** Idle ticks run before timing, so the numbers are not of JIT states or the settle's tail. */
    static final int WARMUP = 200;

    /** Idle ticks timed. */
    static final int TIMED = 400;

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void anIdleCapitalHullCostsLittleATick(HullProfile profile) throws IOException, InterruptedException {
        CoscoSandbox.plan(profile).join();
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.of(profile.id())));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n"
                + String.join("\n", stage.announcements()));

        pressures("at RUNNING", harness, run);
        harness.runUntil(manager, WARMUP, () -> false);
        harness.timeStages(TIMED);
        long[] whole = new long[TIMED];
        StackSampler sampler = new StackSampler(Thread.currentThread());
        sampler.start();
        for (int i = 0; i < TIMED; i++) {
            long started = System.nanoTime();
            harness.step(manager);
            whole[i] = System.nanoTime() - started;
        }
        sampler.stop();
        assertEquals(TIMED, harness.timedTicks());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), "she is still RUNNING");

        List<String> rows = new ArrayList<>();
        rows.add("stage,p50_ms,p95_ms,max_ms,mean_ms");
        List<String[]> lines = new ArrayList<>();
        for (Map.Entry<String, long[]> stageTime : harness.stageTimes().entrySet()) {
            lines.add(row(stageTime.getKey(), stageTime.getValue()));
        }
        lines.add(row("WHOLE TICK", whole));
        lines.sort((a, b) -> Double.compare(Double.parseDouble(b[2]), Double.parseDouble(a[2])));
        for (String[] line : lines) {
            rows.add(String.join(",", line));
            System.out.printf(Locale.ROOT, "TICKCOST %-44s p50 %8s  p95 %8s  max %8s  mean %8s ms%n", line[0],
                    line[1], line[2], line[3], line[4]);
        }
        sampler.print(25);
        Path report = Path.of("build", "reports", profile.id(), "tick-cost.csv");
        Files.createDirectories(report.getParent());
        Files.write(report, rows);
        pressures("after " + (WARMUP + TIMED) + " idle ticks", harness, run);
        fly(harness, manager, run);
        manager.stop();
    }

    /** Idle stage timings of the flight phase, printed with the same columns. */
    private static void printStages(String label, ScenarioHarness harness, long[] whole) {
        List<String[]> lines = new ArrayList<>();
        for (Map.Entry<String, long[]> stageTime : harness.stageTimes().entrySet()) {
            lines.add(row(stageTime.getKey(), stageTime.getValue()));
        }
        lines.add(row("WHOLE TICK", whole));
        lines.sort((a, b) -> Double.compare(Double.parseDouble(b[2]), Double.parseDouble(a[2])));
        for (String[] line : lines.subList(0, Math.min(14, lines.size()))) {
            System.out.printf(Locale.ROOT, "TICKCOST %s %-40s p50 %8s  p95 %8s  max %8s  mean %8s ms%n", label,
                    line[0], line[1], line[2], line[3], line[4]);
        }
    }

    /**
     * Flies her the way the live tour does: weighed and turned by her own blocks under gravity, Up off
     * her pylons, All Stop into a hover, then Yaw Left held for ten seconds, timing the ticks and
     * reporting what the allocator made of each.
     */
    private static void fly(ScenarioHarness harness, ScenarioManager manager, ScenarioRun run) {
        ScenarioContext ctx = run.context();
        ScenarioShip cosco = ctx.ship(SandboxScenario.capital(run).orElseThrow().shipKey());
        java.util.function.ToDoubleFunction<dev.voidcraft.model.block.BlockTypeId> kg =
                type -> dev.voidcraft.bootstrap.scenario.cosco.CoscoBlocks.of(type) == null ? 1_000.0
                        : dev.voidcraft.bootstrap.scenario.cosco.CoscoBlocks.of(type).massKg();
        harness.world.recentreOnBlocks(cosco.key(), kg);
        var mass = harness.world.state().kinematicsOf(harness.world.handleOf(cosco.key())).orElseThrow().mass();
        var com = mass.centreOfMassInModel();
        double ixx = 0;
        double iyy = 0;
        double izz = 0;
        for (Map.Entry<dev.voidcraft.model.space.BlockCell, dev.voidcraft.model.block.BlockTypeId> block
                : harness.world.placedBlocks(cosco.key()).entrySet()) {
            double m = kg.applyAsDouble(block.getValue());
            double dx = block.getKey().x() + 0.5 - com.x();
            double dy = block.getKey().y() + 0.5 - com.y();
            double dz = block.getKey().z() + 0.5 - com.z();
            ixx += m * (dy * dy + dz * dz);
            iyy += m * (dx * dx + dz * dz);
            izz += m * (dx * dx + dy * dy);
        }
        harness.world.setMomentOfInertia(cosco.key(),
                new dev.voidcraft.model.ship.InertiaTensor(ixx, 0, 0, 0, iyy, 0, 0, 0, izz));
        harness.world.integrateRotation(true);
        harness.world.gravity(dev.voidcraft.model.helm.AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
        harness.world.linearDamping(0.0);
        System.out.printf(Locale.ROOT, "TICKCOST flight: mass %.4g kg, inertia (%.3g, %.3g, %.3g) kg m^2%n",
                mass.massKg(), ixx, iyy, izz);
        CrewSeat helm = ctx.crew().seat("tick-cost pilot", cosco, dev.voidcraft.model.station.StationRoles.HELM, true);
        ctx.crew().helm(helm, dev.voidcraft.adapter.fabric.bridge.HelmManeuvers.UP);
        harness.runUntil(manager, 100, () -> false);
        ctx.crew().helm(helm, dev.voidcraft.adapter.fabric.bridge.HelmManeuvers.ALL_STOP);
        harness.runUntil(manager, 100, () -> false);
        report("hovering", ctx, cosco, harness);
        double headingBefore = heading(harness, cosco);
        ctx.crew().helm(helm, dev.voidcraft.adapter.fabric.bridge.HelmManeuvers.YAW_LEFT);
        harness.timeStages(200);
        long[] whole = new long[200];
        for (int i = 0; i < 200; i++) {
            long started = System.nanoTime();
            harness.step(manager);
            whole[i] = System.nanoTime() - started;
            if (i % 50 == 49) {
                report("yaw left tick " + (i + 1), ctx, cosco, harness);
            }
        }
        double turned = Math.toDegrees(heading(harness, cosco) - headingBefore);
        System.out.printf(Locale.ROOT, "TICKCOST flight: ten seconds of Yaw Left turned her %.3f degrees%n", turned);
        printStages("flying", harness, whole);
        ctx.crew().helm(helm, dev.voidcraft.adapter.fabric.bridge.HelmManeuvers.ALL_STOP);
        harness.runUntil(manager, 20, () -> false);
        ctx.crew().release(helm, ctx.now());
    }

    private static double heading(ScenarioHarness harness, ScenarioShip ship) {
        var frame = harness.world.state().frameOf(harness.world.handleOf(ship.key())).orElseThrow();
        var bow = frame.rotation().rotate(new dev.voidcraft.model.space.ModelVector(0, 0, 1));
        return Math.atan2(bow.x(), bow.z());
    }

    private static void report(String when, ScenarioContext ctx, ScenarioShip ship, ScenarioHarness harness) {
        var solution = ctx.systems().propulsion().solutionOf(ship.key()).orElseThrow();
        var kinematics = harness.world.state().kinematicsOf(harness.world.handleOf(ship.key())).orElseThrow();
        Map<dev.voidcraft.model.propulsion.ActuatorExclusionReason, Integer> excluded = new java.util.TreeMap<>();
        solution.feasibility().exclusions().values().forEach(reason -> excluded.merge(reason, 1, Integer::sum));
        long saturated = solution.allocation().commands().stream().filter(c -> c.throttle() >= 0.999).count();
        System.out.printf(Locale.ROOT, "TICKCOST flight %s: outcome %s feasible %d excluded %s saturated %d;"
                        + " demand F %s T %s; achieved F %s T %s; omega %s; v %s%n", when,
                solution.allocation().outcome(), solution.feasibility().feasible().size(), excluded, saturated,
                solution.demand().forceNewtons(), solution.demand().torqueNewtonMetres(),
                solution.allocation().achieved().forceNewtons(), solution.allocation().achieved().torqueNewtonMetres(),
                kinematics.angularVelocityRadiansPerSecond(), kinematics.linearVelocityMetresPerSecond());
    }

    /** How much air her rooms hold: a count of compartments by pressure band, and her vacuum volume. */
    private static void pressures(String when, ScenarioHarness harness, ScenarioRun run) {
        var ship = run.context().ship(SandboxScenario.capital(run).orElseThrow().shipKey()).key();
        var statuses = harness.atmosphereDriver.gas().orElseThrow().statuses(ship);
        int[] bands = new int[5];
        long vacuumCells = 0;
        long cells = 0;
        for (var status : statuses.values()) {
            double kpa = status.pressurePascals() / 1000.0;
            int band = kpa < 5 ? 0 : kpa < 50 ? 1 : kpa < 95 ? 2 : kpa < 105 ? 3 : 4;
            bands[band]++;
            cells += status.volumeCells();
            if (band == 0) {
                vacuumCells += status.volumeCells();
            }
        }
        System.out.printf(Locale.ROOT, "TICKCOST air %s: %d compartments: <5 kPa %d, 5-50 %d, 50-95 %d, 95-105 %d,"
                + " >105 %d; %d of %d cells below 5 kPa%n", when, statuses.size(), bands[0], bands[1], bands[2],
                bands[3], bands[4], vacuumCells, cells);
    }

    /**
     * Samples the ticking thread's stack every half millisecond and counts, for every Voidcraft method on
     * it, the samples it was on the stack for: where an idle tick's time goes, below the stage timings.
     */
    private static final class StackSampler {
        private final Thread target;
        private final java.util.Map<String, Integer> inclusive = new java.util.HashMap<>();
        private final java.util.Map<String, Integer> leaf = new java.util.HashMap<>();
        private volatile boolean running = true;
        private int samples;
        private Thread thread;

        StackSampler(Thread target) {
            this.target = target;
        }

        void start() {
            thread = new Thread(() -> {
                while (running) {
                    StackTraceElement[] stack = target.getStackTrace();
                    synchronized (this) {
                        samples++;
                        if (stack.length > 0) {
                            leaf.merge(stack[0].getClassName() + "." + stack[0].getMethodName(), 1, Integer::sum);
                        }
                        java.util.Set<String> seen = new java.util.HashSet<>();
                        for (StackTraceElement frame : stack) {
                            if (frame.getClassName().startsWith("dev.voidcraft.")
                                    && !frame.getClassName().contains("CoscoTickCostTest")) {
                                String name = frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1)
                                        + "." + frame.getMethodName();
                                if (seen.add(name)) {
                                    inclusive.merge(name, 1, Integer::sum);
                                }
                            }
                        }
                    }
                    try {
                        Thread.sleep(0, 500_000);
                    } catch (InterruptedException stopped) {
                        return;
                    }
                }
            }, "tick-cost-sampler");
            thread.setDaemon(true);
            thread.start();
        }

        void stop() throws InterruptedException {
            running = false;
            thread.join();
        }

        synchronized void print(int top) {
            System.out.println("TICKCOST profile: " + samples + " samples");
            leaf.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(top).forEach(e ->
                    System.out.printf(Locale.ROOT, "TICKCOST leaf %5.1f%% %s%n", 100.0 * e.getValue() / samples,
                            e.getKey()));
            inclusive.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(3 * top).forEach(e ->
                    System.out.printf(Locale.ROOT, "TICKCOST incl %5.1f%% %s%n", 100.0 * e.getValue() / samples,
                            e.getKey()));
        }
    }

    private static String[] row(String stage, long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        double mean = Arrays.stream(sorted).average().orElse(0) / 1e6;
        return new String[] {stage, ms(sorted[sorted.length / 2]), ms(sorted[(int) (sorted.length * 0.95)]),
            ms(sorted[sorted.length - 1]), String.format(Locale.ROOT, "%.3f", mean)};
    }

    private static String ms(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1e6);
    }
}
