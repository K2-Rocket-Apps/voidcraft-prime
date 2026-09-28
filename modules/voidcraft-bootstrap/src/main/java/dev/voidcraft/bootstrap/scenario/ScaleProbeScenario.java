package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.scenario.cosco.CoscoShape;
import dev.voidcraft.bootstrap.scenario.cosco.ScaleProbeHull;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * {@code /voidcraftdev scenario scaleprobe [thousands of blocks]}: build a USS Cosco-shaped hull of a
 * chosen size and measure what it costs the server (Issue #270, ADR-0069).
 *
 * <p>The hull is {@link ScaleProbeHull}: the Cosco's silhouette and roughly her density, with no
 * named rooms. The run streams it into a real ship ({@link ScenarioBuild#streamedShip}), then waits,
 * measuring, until discovery has read every cell, the atmosphere mirror has classified them, and the
 * power and compartment topologies have either published or been refused as too large. It then
 * holds still for {@value #IDLE_TICKS} ticks to measure the tick time the standing hull costs, and
 * reports every number on one {@code SCALEPROBE} line a script can parse. The ship stays until
 * {@code scenario stop}, so a live script can walk a player to its extremities and see whether it
 * stays loaded.
 *
 * <p>Nobody is aboard and nothing fires. It is a measurement, not a ship to fly.
 */
public final class ScaleProbeScenario implements ScenarioDefinition {

    static final String PROBE = "Scale Probe";

    /** How long the standing hull is measured for. */
    static final int IDLE_TICKS = 600;

    /** How long the settle step may go without any of its readings moving. */
    static final int SETTLE_STALL_TICKS = 2_400;

    /** Room left round the hull's bounds in the arena. */
    static final int ARENA_MARGIN = 24;

    /**
     * The calibration the size is turned into a length by: blocks ≈ 216k × (length / 300)^2.61, fitted to
     * {@link ScaleProbeHull}'s own counts over the Cosco's final silhouette (300 → 215,879; 400 → 442,833;
     * 500 → 793,484; 600 → 1,317,685). The first silhouette, which the live probe of ADR-0069 measured,
     * was thinner: 169k × (length / 300)^2.68, so its 1,000k run was 582 long and 1,059,324 blocks.
     */
    static int lengthFor(int thousandBlocks) {
        double length = 300.0 * Math.pow(thousandBlocks / 216.0, 1.0 / 2.61);
        return (int) Math.max(150, Math.min(900, Math.round(length)));
    }

    @Override
    public String id() {
        return "scaleprobe";
    }

    @Override
    public String title() {
        return "SCALE PROBE";
    }

    @Override
    public String summary() {
        return "build a USS Cosco-shaped hull of about N thousand blocks and measure what it costs the server:"
                + " commit, discovery, atmosphere, power and compartment topology, tick time and memory";
    }

    @Override
    public Optional<ScenarioSize> size() {
        return Optional.of(new ScenarioSize("thousand blocks", 25, 1_500, 250));
    }

    @Override
    public ArenaPlan arena() {
        return planFor(lengthFor(250));
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        return planFor(lengthFor(run.context().size()));
    }

    static ArenaPlan planFor(int length) {
        BlockRegion bounds = new CoscoShape(length).bounds();
        return new ArenaPlan(Math.min(0, bounds.min().x() - ARENA_MARGIN), Math.max(0, bounds.max().x() + ARENA_MARGIN),
                Math.min(0, bounds.min().z() - ARENA_MARGIN), Math.max(0, bounds.max().z() + ARENA_MARGIN),
                Math.min(ArenaPlan.MAX_HEIGHT, bounds.max().y() + 16));
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        int length = lengthFor(run.context().size());
        ScaleProbeHull[] hull = new ScaleProbeHull[1];
        Readings readings = new Readings();
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "probe-pad", r -> {
            BlockCell at = r.context().requireSite().cell(0, 1, 0);
            int keel = (int) Math.round(0.22 * length);
            return BlockRegion.between(new BlockCell(at.x() - 6, at.y() - 1, at.z() - keel),
                    new BlockCell(at.x() + 6, at.y() - 1, at.z() + keel));
        }));
        steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, PROBE,
                r -> r.context().requireSite().cell(0, 1, 0),
                (r, ship) -> ship.plateCentre(),
                (r, ship) -> {
                    hull[0] = new ScaleProbeHull(length);
                    r.beat(String.format(Locale.ROOT, "SCALEPROBE hull length=%d blocks=%d components=%d sections=%d"
                                    + " bounds=%s", length, hull[0].blockCount(), hull[0].componentCount(),
                            hull[0].sections().size(), hull[0].bounds()));
                    return hull[0];
                },
                ScenarioBuild.fitted(List.of(), PowerTypes.GENERATOR, 1)));
        steps.add(new ScenarioStep("probe-settle",
                "discovery, the atmosphere mirror and both topologies to finish with the probe",
                ScenarioLifecycle.SETUP, SETTLE_STALL_TICKS,
                r -> readings.settleStart = r.context().now().tick(),
                r -> settle(r, readings),
                r -> "last readings: " + readings.describe(), true));
        steps.add(new ScenarioStep("probe-idle", "the standing hull to be measured for " + IDLE_TICKS + " ticks",
                ScenarioLifecycle.SETUP, IDLE_TICKS + 20,
                r -> {
                    readings.idleTickNanos.clear();
                    readings.idleTicks = 0;
                },
                r -> {
                    // A stage that cannot time its ticks (the in-process one) still waits them out.
                    OptionalLong last = r.context().stage().lastServerTickNanos();
                    last.ifPresent(readings.idleTickNanos::add);
                    return ++readings.idleTicks >= IDLE_TICKS ? StepOutcome.DONE : StepOutcome.CONTINUE;
                },
                r -> readings.idleTicks + " of " + IDLE_TICKS + " ticks waited", false));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "probe-report", "report what the probe cost",
                r -> report(r, readings, hull[0])));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "probe-stands",
                "the probe to stand for inspection until scenario stop", SandboxScenario.HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= SandboxScenario.HOLD_TICKS ? StepOutcome.goTo("probe-stands")
                        : StepOutcome.CONTINUE,
                held -> "the probe stands until /voidcraftdev scenario stop"));
        return steps;
    }

    private static StepOutcome settle(ScenarioRun run, Readings readings) {
        ScenarioContext ctx = run.context();
        ShipKey ship = ctx.ship(PROBE).key();
        ShipBuildProgress build = ctx.systems().build();
        long now = ctx.now().tick();
        long elapsed = now - readings.settleStart;
        long discovery = build.discoveryPendingCells(ship);
        long atmosphere = build.atmospherePendingCells(ship);
        boolean atmosphereWhole = build.atmosphereWholeShipPending(ship);
        ShipBuildProgress.Topology power = build.power(ship);
        ShipBuildProgress.Topology compartments = build.compartments(ship);
        int components = ctx.systems().registry().recordsOf(ship).size();
        String snapshot = discovery + "/" + atmosphere + "/" + atmosphereWhole + "/" + power + "/" + compartments
                + "/" + components;
        boolean moved = !snapshot.equals(readings.lastSnapshot);
        readings.lastSnapshot = snapshot;
        readings.components = components;
        readings.power = power;
        readings.compartments = compartments;
        if (discovery == 0 && readings.discoveryTicks < 0) {
            readings.discoveryTicks = elapsed;
            run.beat("SCALEPROBE discovery complete after " + elapsed + " ticks: " + components + " components");
        }
        if (atmosphere == 0 && !atmosphereWhole && readings.atmosphereTicks < 0) {
            readings.atmosphereTicks = elapsed;
            run.beat("SCALEPROBE atmosphere mirror classified after " + elapsed + " ticks");
        }
        if (power.current() && readings.powerTicks < 0) {
            readings.powerTicks = elapsed;
            run.beat("SCALEPROBE power topology published after " + elapsed + " ticks (graph " + power.size()
                    + " of at most " + power.maxInput() + ")");
        }
        if (compartments.current() && readings.compartmentTicks < 0) {
            readings.compartmentTicks = elapsed;
            run.beat("SCALEPROBE compartment topology published after " + elapsed + " ticks ("
                    + compartments.size() + " regions of at most " + compartments.maxInput() + ")");
        }
        boolean powerSettled = readings.powerTicks >= 0 || (readings.discoveryTicks >= 0 && power.refusedForSize());
        boolean compartmentsSettled = readings.compartmentTicks >= 0
                || (readings.atmosphereTicks >= 0 && compartments.refusedForSize());
        if (readings.discoveryTicks >= 0 && readings.atmosphereTicks >= 0 && powerSettled && compartmentsSettled) {
            return StepOutcome.DONE;
        }
        return moved ? StepOutcome.PROGRESS : StepOutcome.CONTINUE;
    }

    private static void report(ScenarioRun run, Readings readings, ScaleProbeHull hull) {
        ScenarioContext ctx = run.context();
        Runtime runtime = Runtime.getRuntime();
        long heapBefore = runtime.totalMemory() - runtime.freeMemory();
        System.gc();
        long heapAfter = runtime.totalMemory() - runtime.freeMemory();
        List<Long> sorted = new ArrayList<>(readings.idleTickNanos);
        Collections.sort(sorted);
        run.beat(String.format(Locale.ROOT,
                "SCALEPROBE result length=%d blocks=%d components=%d discovery_ticks=%d atmosphere_ticks=%d"
                        + " power=%s compartments=%s idle_mspt_p50=%.2f idle_mspt_p95=%.2f idle_mspt_p99=%.2f"
                        + " idle_mspt_max=%.2f heap_mb=%d heap_after_gc_mb=%d heap_max_mb=%d",
                hull.shape().length(), hull.blockCount(), readings.components, readings.discoveryTicks,
                readings.atmosphereTicks, topology(readings.powerTicks, readings.power),
                topology(readings.compartmentTicks, readings.compartments), ms(sorted, 0.50), ms(sorted, 0.95),
                ms(sorted, 0.99), sorted.isEmpty() ? 0.0 : sorted.get(sorted.size() - 1) / 1e6, heapBefore >> 20,
                heapAfter >> 20, runtime.maxMemory() >> 20));
        ScenarioShip ship = ctx.ship(PROBE);
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        BlockRegion bounds = hull.bounds();
        CoscoShape shape = hull.shape();
        List<String> points = new ArrayList<>();
        point(read, ship, "bow", new BlockCell(0, (int) Math.round(shape.saucer().topAt(shape.saucer().radius() - 2)),
                bounds.max().z() - 2), points);
        point(read, ship, "stern", new BlockCell(0, 3, bounds.min().z() + 4), points);
        point(read, ship, "port_nacelle_tail", new BlockCell((int) Math.round(shape.portNacelle().cx()),
                (int) Math.round(shape.portNacelle().cy() + shape.portNacelle().radius()) + 1,
                (int) Math.round(shape.portNacelle().rearZ()) + 2), points);
        point(read, ship, "bridge", new BlockCell(0, (int) Math.round(shape.bridgeDome().baseY()
                + shape.bridgeDome().rise()) + 2, (int) Math.round(shape.bridgeDome().cz())), points);
        run.beat("SCALEPROBE points " + String.join(" ", points));
    }

    private static void point(ScenarioReadouts read, ScenarioShip ship, String name, BlockCell local,
            List<String> into) {
        Optional<WorldPoint> world = read.world(ship, ship.local(local));
        world.ifPresent(p -> into.add(String.format(Locale.ROOT, "%s=%.1f,%.1f,%.1f", name, p.x(), p.y(), p.z())));
    }

    private static String topology(long ticks, ShipBuildProgress.Topology state) {
        if (ticks >= 0) {
            return "published@" + ticks + "(" + state.size() + "/" + state.maxInput() + ")";
        }
        return state != null && state.refusedForSize()
                ? "refused(" + state.size() + ">" + state.maxInput() + ")"
                : "pending";
    }

    private static double ms(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return 0.0;
        }
        int index = (int) Math.min(sorted.size() - 1, Math.max(0, Math.ceil(p * sorted.size()) - 1));
        return sorted.get(index) / 1e6;
    }

    /** What the probe has measured so far. */
    private static final class Readings {
        long settleStart;
        long discoveryTicks = -1;
        long atmosphereTicks = -1;
        long powerTicks = -1;
        long compartmentTicks = -1;
        int components;
        ShipBuildProgress.Topology power;
        ShipBuildProgress.Topology compartments;
        String lastSnapshot;
        int idleTicks;
        final List<Long> idleTickNanos = new ArrayList<>();

        String describe() {
            return "discovery " + discoveryTicks + ", atmosphere " + atmosphereTicks + ", power " + power
                    + ", compartments " + compartments + ", components " + components;
        }
    }
}
