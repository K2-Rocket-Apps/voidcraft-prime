package dev.voidcraft.verification.issue7;

import com.mojang.brigadier.context.CommandContext;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.adapter.vs.VsShipApiBackend;
import dev.voidcraft.domain.conformance.ConformanceReport;
import dev.voidcraft.domain.conformance.ShipApiConformance;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Server half of the Issue #7 Ship API conformance probe.
 *
 * <p>It runs the <b>real</b> {@code VsShipAdapter} against a real dedicated server with real
 * Valkyrien Skies behind it, and runs the <b>same</b> {@code ShipApiConformance} suite the fake is
 * held to on every build. Nothing about the checks is re-implemented here — that is the point. A
 * conformance suite that had a live variant and a unit-test variant would drift apart on exactly the
 * refusals that matter, because nobody writes the same refusal twice.
 *
 * <p>It registers no gameplay content. Its {@code /vcconform} command is the harness's control
 * channel so the scenario can be driven from a server console instead of a human's hands, which is
 * the same separation Issue #5's probe kept and the same one {@code AGENTS.md} requires.
 *
 * <h2>It runs a miniature tick driver, on purpose</h2>
 *
 * <p>Each server tick it does phase P0 (reconcile), phase P1 (drain results), and phase P10 (publish
 * an actuator frame) for every active ship. That is not scaffolding: without it the adapter's
 * physics loop never turns, {@code kinematicsOf} would refuse forever with
 * {@code PHYSICS_VIEW_UNAVAILABLE}, and the run would "pass" having exercised nothing. ADR-0006 D4
 * says every active ship has a frame published in P10 of every tick and that a ship with no thrust
 * publishes a zero wrench; this publishes a zero wrench.
 */
public final class ConformanceProbe implements ModInitializer {

    /** Bounded, because an index build walks the extent in pieces and must be seen to do so. */
    private static final int MAX_INDEX_BATCHES = 512;

    /** Ticks the drain stays paused after `arm`; six seconds at twenty ticks per second. */
    private static final int ARM_TICKS = 120;

    private static volatile VsShipAdapter adapter;
    private static final AtomicLong ticks = new AtomicLong();
    /**
     * Ticks for which the driver has asked this probe not to drain.
     *
     * <p>Two conformance rows assert what happens to a <b>queued</b> physics result, and over an
     * empty ring they assert 0 == 0 ΓÇö a reviewer proved that by deleting the bridge's handle guard
     * and watching every row still pass. This adapter cannot queue a result synchronously, so the
     * harness arranges it: `vcconform arm` stops the drain for a moment, the ring fills at 60 Hz,
     * and `vcconform run` then finds it non-empty. Publishing continues throughout, so nothing else
     * about the tick changes.
     */
    private static final AtomicInteger drainPause = new AtomicInteger();
    private static final AtomicInteger drained = new AtomicInteger();
    private static final AtomicInteger dropped = new AtomicInteger();

    @Override
    public void onInitialize() {
        Evidence.record("probe-initialised", Evidence.fields(
                "source", Evidence.source(),
                "evidenceFile", Evidence.file().toString()));

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            adapter = VsShipAdapter.attachTo(server);
            Evidence.record("adapter-attached", Evidence.fields(
                "levels", countLevels(server)));
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> Evidence.record("server-stopping",
                Evidence.fields("ticks", ticks.get(), "writeFailures", Evidence.writeFailures())));

        ServerTickEvents.END_SERVER_TICK.register(this::driveTick);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) ->
                dispatcher.register(Commands.literal("vcconform")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("status").executes(ConformanceProbe::commandStatus))
                        .then(Commands.literal("run").executes(ConformanceProbe::commandRun))
                        .then(Commands.literal("baseline").executes(ConformanceProbe::commandBaseline))
                        .then(Commands.literal("arm").executes(ConformanceProbe::commandArm))));
    }

    private static int countLevels(MinecraftServer server) {
        int levels = 0;
        for (var ignored : server.getAllLevels()) {
            levels++;
        }
        return levels;
    }

    /**
     * One server tick, in the phases ADR-0002 names.
     *
     * <p>Deliberately minimal — this is not Voidcraft's tick driver, which
     * {@code voidcraft-application} owns and which no issue has built yet. It is the smallest loop
     * that makes the adapter's own contract observable.
     */
    private void driveTick(MinecraftServer server) {
        VsShipAdapter current = adapter;
        if (current == null) {
            return;
        }
        long tick = ticks.incrementAndGet();
        try {
            current.beginTick(server.getTickCount());
            current.reconcileLifecycle();

            boolean draining = drainPause.get() <= 0;
            if (!draining) {
                drainPause.decrementAndGet();
            }
            for (ShipHandle ship : current.directory().activeShips()) {
                if (draining) {
                    var summary =
                            current.physics().drainResults(ship, frame -> drained.incrementAndGet());
                    dropped.addAndGet(summary.droppedBySupersession());
                }

                current.physics().publish(new ActuatorFrame(
                        ship,
                        current.nextFrameVersion(),
                        current.tick(),
                        ActuatorGeneration.INITIAL,
                        Wrench.ZERO));
            }
        } catch (RuntimeException failure) {
            // A thrown tick would take the server down and lose the evidence that says why. The
            // failure is recorded and the run continues so the checker sees it.
            Evidence.record("tick-failed", Evidence.fields(
                    "tick", tick,
                    "exception", failure.getClass().getName(),
                    "message", String.valueOf(failure.getMessage())));
        }
    }

    /** Stops draining for a moment so the next `run` finds a queued physics result. */
    private static int commandArm(CommandContext<CommandSourceStack> context) {
        // Long enough to still be paused when `run` arrives. The driver sleeps three seconds
        // between arm and run, which is about sixty ticks; an earlier value of forty had expired by
        // then and the two rows this exists for failed rather than passed ΓÇö the right direction for
        // a claim the backend makes about itself, and how the window was found to be too short.
        drainPause.set(ARM_TICKS);
        Evidence.record("armed", Evidence.fields("pausedTicks", ARM_TICKS));
        context.getSource().sendSuccess(() -> Component.literal("vcconform armed"), false);
        return 1;
    }

    private static int commandStatus(CommandContext<CommandSourceStack> context) {
        VsShipAdapter current = adapter;
        if (current == null) {
            context.getSource().sendSuccess(() -> Component.literal("vcconform: no adapter"), false);
            return 0;
        }
        int active = current.directory().activeShips().size();
        Evidence.record("status", Evidence.fields(
                "activeShips", active,
                "ticks", ticks.get(),
                "physicsFramesDrained", drained.get(),
                "physicsFramesDropped", dropped.get()));
        context.getSource().sendSuccess(
                () -> Component.literal("vcconform status activeShips=" + active), false);
        return active;
    }

    /**
     * Discovers the fixture, then runs the shared contract suite against the live adapter.
     *
     * <p>The fixture is <b>discovered rather than supplied</b>: the driver knows where it built a
     * platform, but it does not know which cell Valkyrien Skies assembled into the ship or where the
     * shipyard put it. Reading that back through {@code extentOf} and {@code sampleRegion} is both
     * the honest way to find it and, in itself, the bounded index build ADR-0006 D5 says those two
     * operations exist for.
     */
    private static int commandRun(CommandContext<CommandSourceStack> context) {
        VsShipAdapter current = adapter;
        if (current == null) {
            Evidence.record("run-refused", Evidence.fields("reason", "no adapter attached"));
            return 0;
        }
        List<ShipHandle> active = new ArrayList<>(current.directory().activeShips());
        if (active.isEmpty()) {
            Evidence.record("run-refused", Evidence.fields("reason", "no active ship"));
            context.getSource().sendSuccess(() -> Component.literal("vcconform: no active ship"), false);
            return 0;
        }
        ShipHandle ship = active.get(0);

        Fixture fixture = discoverFixture(current, ship);
        if (fixture == null) {
            Evidence.record("run-refused", Evidence.fields(
                    "reason", "no solid cell found in the ship's extent", "ship", ship.toString()));
            return 0;
        }

        ActorKey stationed = null;
        ActorKey absent = null;
        List<ServerPlayer> players = context.getSource().getServer().getPlayerList().getPlayers();
        if (!players.isEmpty()) {
            stationed = new ActorKey(players.get(0).getId());
        }
        if (players.size() > 1) {
            // The second client. A reviewer pointed out that the absent-actor row was skipping for
            // a stated reason that was false of this run ΓÇö the driver puts ConformBravo eight blocks
            // off the ship, which is exactly the actor the row needs. It was being passed null by
            // choice, not by inability.
            absent = new ActorKey(players.get(1).getId());
        }

        // A dimension this server really has and the ship is not in. A fabricated key is refused by
        // any adapter that maps a dimension at all, so it cannot catch one that ignores the
        // dimension when the dimension is real.
        DimensionKey otherDimension = otherRealDimension(context.getSource().getServer(), current, ship);

        VsShipApiBackend backend = VsShipApiBackend.over(
                current, ship, fixture.occupied, fixture.vacant, fixture.occupied, stationed, absent,
                drainPause.get() > 0, otherDimension);
        ConformanceReport report = ShipApiConformance.run(backend);

        Evidence.record("conformance-report", reportFields(report, fixture, stationed));
        for (ConformanceReport.CheckResult result : report.results()) {
            Evidence.record("conformance-check", Evidence.fields(
                    "id", result.id(),
                    "outcome", result.outcome().name(),
                    "detail", result.detail()));
        }

        context.getSource().sendSuccess(() -> Component.literal(
                "vcconform run passed=" + report.count(dev.voidcraft.domain.conformance.CheckOutcome.PASSED)
                        + " failed=" + report.failures().size()
                        + " skipped=" + report.skips().size()), false);
        return report.passed() ? 1 : 0;
    }

    private static Map<String, Object> reportFields(ConformanceReport report,
                                                    Fixture fixture,
                                                    ActorKey stationed) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("backend", report.backend());
        fields.put("checks", report.results().size());
        fields.put("passed", report.count(dev.voidcraft.domain.conformance.CheckOutcome.PASSED));
        fields.put("failed", report.failures().size());
        fields.put("skipped", report.skips().size());
        fields.put("occupiedCell", List.of(fixture.occupied.x(), fixture.occupied.y(), fixture.occupied.z()));
        fields.put("vacantCell", List.of(fixture.vacant.x(), fixture.vacant.y(), fixture.vacant.z()));
        fields.put("extentCells", fixture.extentCells);
        fields.put("indexBatches", fixture.batches);
        fields.put("solidCellsSeen", fixture.solidSeen);
        fields.put("actor", stationed == null ? null : stationed.value());
        fields.put("physicsFramesDrained", drained.get());
        fields.put("physicsFramesDropped", dropped.get());
        fields.put("ticks", ticks.get());
        return fields;
    }

    private record Fixture(BlockCell occupied, BlockCell vacant, long extentCells, int batches, int solidSeen) {
    }

    /**
     * A dimension this server really has, that the fixture ship is not in.
     *
     * <p>Read from the server's own level list rather than assumed, so that a server configured
     * without the nether simply reports no such dimension and the row skips honestly instead of
     * failing for the wrong reason.
     */
    private static DimensionKey otherRealDimension(MinecraftServer server,
                                                   VsShipAdapter adapter,
                                                   ShipHandle ship) {
        ShipResult<dev.voidcraft.model.space.ShipFrame> frame = adapter.state().frameOf(ship);
        DimensionKey shipDimension = frame.isAvailable() ? frame.orElseThrow().dimension() : null;
        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation id = level.dimension().location();
            DimensionKey candidate = new DimensionKey(id.getNamespace(), id.getPath());
            if (!candidate.equals(shipDimension)) {
                return candidate;
            }
        }
        return null;
    }

    /** Iterations per measured operation. Enough to average out a tick boundary, small enough to fit one. */
    private static final int BASELINE_ITERATIONS = 2000;

    /**
     * Allocation and latency for the operations Issue #9's index build and Issue #20's hit mapping
     * will call in a loop.
     *
     * <p><b>This records a baseline; it does not gate one.</b> ADR-0003 owns the budgets and states
     * that no reference server is registered, so a number measured on one four-vCPU cloud host is a
     * starting point rather than a threshold. What it is good for is a regression: the next run of
     * this harness on the same host can be compared against it, and a snapshot that starts
     * allocating per block will show up.
     *
     * <p>Allocation is read from {@code ThreadMXBean.getThreadAllocatedBytes}, which counts bytes
     * this thread allocated in TLABs. It is the only allocation measure available without attaching
     * a profiler to a running server, and it is exact enough to tell "a few objects per call" from
     * "an object per cell".
     */
    private static int commandBaseline(CommandContext<CommandSourceStack> context) {
        VsShipAdapter current = adapter;
        if (current == null) {
            return 0;
        }
        List<ShipHandle> active = new ArrayList<>(current.directory().activeShips());
        if (active.isEmpty()) {
            Evidence.record("baseline-refused", Evidence.fields("reason", "no active ship"));
            return 0;
        }
        ShipHandle ship = active.get(0);
        Fixture fixture = discoverFixture(current, ship);
        if (fixture == null) {
            Evidence.record("baseline-refused", Evidence.fields("reason", "no fixture"));
            return 0;
        }
        BlockRegion region = current.blocks().extentOf(ship).orElseThrow();

        measure("frameOf", () -> current.state().frameOf(ship));
        measure("kinematicsOf", () -> current.state().kinematicsOf(ship));
        measure("sample", () -> current.blocks().sample(ship, fixture.occupied));
        measure("extentOf", () -> current.blocks().extentOf(ship));
        // Divided by the region's cell count when reported, so the interesting number — cost per
        // cell — is the one a caller sizing a batch actually needs.
        measureRegion("sampleRegion", region, () -> current.blocks().sampleRegion(ship, region));

        context.getSource().sendSuccess(() -> Component.literal("vcconform baseline recorded"), false);
        return 1;
    }

    private static void measure(String operation, Runnable body) {
        measureRegion(operation, null, body);
    }

    private static void measureRegion(String operation, BlockRegion region, Runnable body) {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long id = Thread.currentThread().getId();

        // Warm up before measuring: the first few hundred calls measure the JIT, not the adapter.
        for (int index = 0; index < BASELINE_ITERATIONS / 4; index++) {
            body.run();
        }
        long bytesBefore = threads.getThreadAllocatedBytes(id);
        long nanosBefore = System.nanoTime();
        for (int index = 0; index < BASELINE_ITERATIONS; index++) {
            body.run();
        }
        long nanos = System.nanoTime() - nanosBefore;
        long bytes = threads.getThreadAllocatedBytes(id) - bytesBefore;

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("operation", operation);
        fields.put("iterations", BASELINE_ITERATIONS);
        fields.put("nanosPerCall", (double) nanos / BASELINE_ITERATIONS);
        fields.put("bytesPerCall", (double) bytes / BASELINE_ITERATIONS);
        if (region != null) {
            fields.put("cells", region.cellCount());
            fields.put("nanosPerCell", (double) nanos / BASELINE_ITERATIONS / region.cellCount());
            fields.put("bytesPerCell", (double) bytes / BASELINE_ITERATIONS / region.cellCount());
        }
        Evidence.record("baseline", fields);
    }

    /**
     * Walks the ship's extent in bounded pieces and returns the first solid cell it finds, plus a
     * vacant cell inside the same claim.
     *
     * <p>This is the "bounded index build over a rehydrated ship" the issue asks for, run against a
     * real ship rather than a fixture: the extent comes from the engine, the batch size comes from
     * the port, and no call reads more than the port says it will answer.
     */
    private static Fixture discoverFixture(VsShipAdapter adapter, ShipHandle ship) {
        ShipResult<BlockRegion> extent = adapter.blocks().extentOf(ship);
        if (!extent.isAvailable()) {
            Evidence.record("extent-refused", Evidence.fields(
                    "code", extent.fault().orElseThrow().code().name()));
            return null;
        }
        BlockRegion region = extent.orElseThrow();
        long budget = adapter.blocks().maxSampleRegionCells();
        Evidence.record("extent", Evidence.fields(
                "min", List.of(region.min().x(), region.min().y(), region.min().z()),
                "max", List.of(region.max().x(), region.max().y(), region.max().z()),
                "cells", region.cellCount(),
                "batchBudget", budget));

        // A batch is a slab of whole y and z at a bounded x-thickness, so no batch exceeds the
        // port's declared bound and the walk is proportional to the ship rather than to the world.
        long spanY = (long) region.max().y() - region.min().y() + 1L;
        long spanZ = (long) region.max().z() - region.min().z() + 1L;
        int thickness = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, budget / Math.max(1L, spanY * spanZ)));

        BlockCell occupied = null;
        BlockCell vacant = null;
        int batches = 0;
        int solidSeen = 0;
        for (int x = region.min().x(); x <= region.max().x() && batches < MAX_INDEX_BATCHES; x += thickness) {
            int lastX = Math.min(region.max().x(), x + thickness - 1);
            BlockRegion slab = BlockRegion.between(
                    new BlockCell(x, region.min().y(), region.min().z()),
                    new BlockCell(lastX, region.max().y(), region.max().z()));
            ShipResult<List<BlockSample>> samples = adapter.blocks().sampleRegion(ship, slab);
            batches++;
            if (!samples.isAvailable()) {
                Evidence.record("sample-region-refused", Evidence.fields(
                        "code", samples.fault().orElseThrow().code().name(),
                        "cells", slab.cellCount()));
                continue;
            }
            for (BlockSample sample : samples.orElseThrow()) {
                if (sample.solid()) {
                    solidSeen++;
                    if (occupied == null) {
                        occupied = sample.cell();
                    }
                } else if (vacant == null) {
                    // Taken from inside the extent, and the first live run is why.
                    //
                    // An earlier version searched upward from a solid cell, which finds air that is
                    // inside the ship's full-height chunk claim but outside its world volume — so
                    // the locator answered "no ship here" and the claim-is-not-occupancy check
                    // skipped rather than running. A real 7x7 plate sits inside an 8x8 voxel bound,
                    // so there is always air inside the extent, and that is where to look.
                    vacant = sample.cell();
                }
            }
        }
        if (occupied == null) {
            return null;
        }
        if (vacant == null) {
            // A ship whose extent is solid to every corner cannot demonstrate the distinction. The
            // suite reports that as a skip rather than passing it, and the evidence gate rejects an
            // unexpected skip, so this cannot pass unnoticed.
            vacant = occupied.offset(0, 1, 0);
        }
        return new Fixture(occupied, vacant, region.cellCount(), batches, solidSeen);
    }
}
