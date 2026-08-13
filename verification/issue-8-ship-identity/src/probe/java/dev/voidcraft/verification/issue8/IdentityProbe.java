package dev.voidcraft.verification.issue8;

import com.mojang.brigadier.context.CommandContext;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

/**
 * Server half of the Issue #8 ship identity persistence probe.
 *
 * <p>It runs the <b>real</b> {@code VsShipAdapter}, with the real Issue #8 identity persistence
 * behind it ({@code ShipIdentityRegistry}, {@code FileShipIdentityStore}), inside a real dedicated
 * server. Unlike Issue #7's conformance probe, this one is not testing the Ship API's answers — it
 * exists for exactly one fact: does {@code VsShipAdapter.attachTo(server)} resolve the same {@code
 * ShipKey} for the same physical ship before a server restart as it does after one. The driver script
 * boots this probe, restarts the whole server process, and boots it again against the same world
 * save; this class's job on each boot is only to attach the adapter, keep its tick-driven physics loop
 * turning so a ship actually reaches and stays {@code ACTIVE}, and report what it currently tracks
 * through {@code /vcidentity status} so the driver can read the {@code ShipKey} back out of the
 * evidence file.
 *
 * <h2>It runs a miniature tick driver, on purpose</h2>
 *
 * <p>Same reason as Issue #7's probe: without phase P0 (reconcile) and P10 (publish a frame) running
 * every tick, the adapter's physics loop never turns and the ship never leaves {@code DISCOVERED}.
 * This is the smallest loop that makes that happen, copied from {@code ConformanceProbe}.
 */
public final class IdentityProbe implements ModInitializer {

    private static volatile VsShipAdapter adapter;
    private static final AtomicLong ticks = new AtomicLong();

    @Override
    public void onInitialize() {
        Evidence.record("probe-initialised", Evidence.fields(
                "source", Evidence.source(),
                "evidenceFile", Evidence.file().toString()));

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            adapter = VsShipAdapter.attachTo(server);
            Evidence.record("adapter-attached", Evidence.fields("levels", countLevels(server)));
        });

        // This is the event Issue #8's flushForShutdown() hangs off of. Recording it here, from the
        // probe rather than the adapter, is what lets the driver script tell "the server actually
        // reached a clean stop" apart from "the process was killed" in the evidence timeline.
        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
                Evidence.record("server-stopping",
                        Evidence.fields("ticks", ticks.get(), "writeFailures", Evidence.writeFailures())));

        ServerTickEvents.END_SERVER_TICK.register(this::driveTick);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) ->
                dispatcher.register(Commands.literal("vcidentity")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("status").executes(IdentityProbe::commandStatus))));
    }

    private static int countLevels(MinecraftServer server) {
        int levels = 0;
        for (var ignored : server.getAllLevels()) {
            levels++;
        }
        return levels;
    }

    /**
     * One server tick: phase P0 (reconcile), then for every active ship drain whatever physics
     * results arrived and publish a zero-wrench actuator frame in P10.
     *
     * <p>Deliberately minimal, exactly like {@code ConformanceProbe.driveTick} — this is not
     * Voidcraft's tick driver, it is the smallest loop that keeps the adapter's own contract turning.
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

            for (ShipHandle ship : current.directory().activeShips()) {
                current.physics().drainResults(ship, frame -> { });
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

    /**
     * Reports what the adapter currently tracks: how many ships are {@code ACTIVE}, and each one's
     * {@code ShipKey} value. This is the single fact both the driver script and the committed evidence
     * checker read back to compare before-restart against after-restart.
     */
    private static int commandStatus(CommandContext<CommandSourceStack> context) {
        VsShipAdapter current = adapter;
        if (current == null) {
            Evidence.record("identity-status", Evidence.fields(
                    "activeShipCount", 0, "shipKeys", List.of(), "adapterAttached", false));
            context.getSource().sendSuccess(() -> Component.literal("vcidentity: no adapter"), false);
            return 0;
        }
        List<ShipHandle> active = new ArrayList<>(current.directory().activeShips());
        List<Long> shipKeys = new ArrayList<>(active.size());
        for (ShipHandle handle : active) {
            shipKeys.add(handle.ship().value());
        }

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("activeShipCount", active.size());
        fields.put("shipKeys", new ArrayList<Object>(shipKeys));
        fields.put("adapterAttached", true);
        fields.put("ticks", ticks.get());
        Evidence.record("identity-status", fields);

        context.getSource().sendSuccess(
                () -> Component.literal("vcidentity status activeShipCount=" + active.size()
                        + " shipKeys=" + shipKeys), false);
        return active.size();
    }
}
