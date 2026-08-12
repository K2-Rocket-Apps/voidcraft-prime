package dev.voidcraft.verification.issue5;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.joml.Vector3d;
import org.joml.Vector3ic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.attachment.AttachmentRegistration;
import org.valkyrienskies.core.api.events.MergeEvent;
import org.valkyrienskies.core.api.events.SplitEvent;
import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.world.ServerShipWorld;
import org.valkyrienskies.core.api.world.connectivity.ConnectionStatus;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.api.VsApi;

/**
 * Server half of the Issue #5 Valkyrien Skies lifecycle probe.
 *
 * <p>It registers no gameplay content. Its whole job is to observe the public
 * Valkyrien Skies API on a dedicated server and to write what it observed to an
 * evidence file, plus a small operator command so the scenario driver can drive
 * the run from the server console instead of from a human's hands.</p>
 *
 * <p>The command is the harness's control channel, not an API. It lives in a
 * development-only mod that is never packaged with Voidcraft, which is the
 * separation AGENTS.md requires when it says capability probes must not become a
 * backdoor gameplay API.</p>
 */
public final class SmokeProbe implements ModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-issue5-smoke");

    /** Ships whose physics-thread probe is attached, so samples can be drained on the server thread. */
    private static final Map<Long, ForceProbeAttachment> FORCE_PROBES = new ConcurrentHashMap<>();

    private static volatile int watchIntervalTicks;
    private static long serverTicks;

    @Override
    public void onInitialize() {
        Evidence.record("probe-initialised", Evidence.fields(
                "evidenceFile", Evidence.file().toString(),
                "requestedBackend", System.getProperty("voidcraft.smoke.requestedBackend", ""),
                "matrix", System.getProperty("voidcraft.smoke.matrix", "")));
        LOGGER.info("Voidcraft Issue #5 lifecycle probe initialised; evidence at {}", Evidence.file());

        registerAttachments();
        registerValkyrienSkiesEvents();

        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            // Anything the physics thread published after the last server tick
            // would otherwise be dropped, which is the one way this probe could
            // lose an observation without its write counter noticing.
            drainPhysicsSamples();
            Evidence.record("server-stopping", Evidence.fields(
                    "splitEventsObserved", SPLIT_EVENTS.get(),
                    "mergeEventsObserved", MERGE_EVENTS.get(),
                    "connectivityRecordLimitPerKind", CONNECTIVITY_RECORD_LIMIT));
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> Evidence.record("server-stopped",
                Evidence.fields("evidenceWriteFailures", Evidence.writeFailures())));
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);

        CommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess, environment) -> dispatcher.register(buildCommand()));
    }

    // ---------------------------------------------------------------------
    // Registration
    // ---------------------------------------------------------------------

    private void registerAttachments() {
        VsApi api = ValkyrienSkies.api();

        AttachmentRegistration.Builder<ForceProbeAttachment> force =
                api.newAttachmentRegistrationBuilder(ForceProbeAttachment.class);
        // Transient on purpose: it holds live physics-thread state, and a
        // serialised copy of that would be a persisted lie about a running
        // simulation.
        force.useTransientSerializer();
        api.registerAttachment(force.build());

        AttachmentRegistration.Builder<ShipMarkerAttachment> marker =
                api.newAttachmentRegistrationBuilder(ShipMarkerAttachment.class);
        marker.useJacksonSerializer();
        api.registerAttachment(marker.build());

        Evidence.record("attachments-registered", Evidence.fields(
                "classes", List.of(ForceProbeAttachment.class.getName(), ShipMarkerAttachment.class.getName())));
    }

    private void registerValkyrienSkiesEvents() {
        VsApi api = ValkyrienSkies.api();

        api.getShipLoadEvent().on((event, handler) -> {
            LoadedServerShip ship = event.getShip();
            Map<String, Object> fields = ShipSnapshot.of(ship, true);
            fields.put("marker", markerOf(ship));
            Evidence.record("vs-ship-load-event", fields);
        });

        // Connectivity-graph events. ADR-0001 recorded that these describe
        // connectivity components rather than ship identity; this harness exists
        // partly to show that in a running server rather than assert it from a
        // signature.
        //
        // Assembling a 7x7 plate emits several hundred of them in a couple of
        // seconds, so the first few of each kind are recorded in full and the
        // rest are counted. The counts are published — a cap nobody can see is
        // indistinguishable from evidence that was never produced.
        api.getSplitEvent().on((event, handler) -> {
            if (shouldRecordConnectivityEvent(SPLIT_EVENTS, SPLIT_EVENTS_THIS_PHASE)) {
                recordSplitEvent(event);
            }
        });

        api.getMergeEvent().on((event, handler) -> {
            if (shouldRecordConnectivityEvent(MERGE_EVENTS, MERGE_EVENTS_THIS_PHASE)) {
                recordMergeEvent(event);
            }
        });
    }

    /**
     * Full connectivity records per event kind before counting takes over.
     *
     * <p>Twenty-five is enough to show the shape of the churn — which roots
     * appear, in what order, with which voxel type — without turning a
     * two-second assembly into three quarters of the evidence file.</p>
     */
    private static final int CONNECTIVITY_RECORD_LIMIT = 25;

    private static final AtomicLong SPLIT_EVENTS = new AtomicLong();
    private static final AtomicLong MERGE_EVENTS = new AtomicLong();
    private static final AtomicLong SPLIT_EVENTS_THIS_PHASE = new AtomicLong();
    private static final AtomicLong MERGE_EVENTS_THIS_PHASE = new AtomicLong();

    /**
     * The budget is per phase, not per run. Assembling the fixture emits several
     * hundred connectivity events in two seconds; a single run-long budget would
     * be spent there, and the split this harness exists to observe — twenty
     * minutes later — would be invisible.
     */
    private static boolean shouldRecordConnectivityEvent(AtomicLong total, AtomicLong thisPhase) {
        total.incrementAndGet();
        return thisPhase.incrementAndGet() <= CONNECTIVITY_RECORD_LIMIT;
    }

    private static void recordSplitEvent(SplitEvent event) {
        Evidence.record("vs-split-event", Evidence.fields(
                "wasPocket", event.getWasPocket(),
                "voxelType", event.getVoxelType(),
                "dimension", String.valueOf(event.getDimensionId()),
                "sequence", SPLIT_EVENTS.get(),
                "oldRoot", Evidence.vector(event.getOldRoot().x(), event.getOldRoot().y(), event.getOldRoot().z()),
                "newRootA", Evidence.vector(event.getNewRootA().x(), event.getNewRootA().y(), event.getNewRootA().z()),
                "newRootB",
                Evidence.vector(event.getNewRootB().x(), event.getNewRootB().y(), event.getNewRootB().z())));
    }

    private static void recordMergeEvent(MergeEvent event) {
        Evidence.record("vs-merge-event", Evidence.fields(
                "stillPocket", event.getStillPocket(),
                "voxelType", event.getVoxelType(),
                "dimension", String.valueOf(event.getDimensionId()),
                "sequence", MERGE_EVENTS.get(),
                "oldRootA", Evidence.vector(event.getOldRootA().x(), event.getOldRootA().y(), event.getOldRootA().z()),
                "oldRootB", Evidence.vector(event.getOldRootB().x(), event.getOldRootB().y(), event.getOldRootB().z()),
                "newRoot", Evidence.vector(event.getNewRoot().x(), event.getNewRoot().y(), event.getNewRoot().z())));
    }

    private void onServerStarted(MinecraftServer server) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("serverThread", Thread.currentThread().getName());
        fields.put("serverThreadId", Thread.currentThread().getId());
        fields.put("javaVersion", System.getProperty("java.version"));
        fields.put("javaVendor", System.getProperty("java.vendor"));
        fields.put("osName", System.getProperty("os.name"));
        fields.put("osArch", System.getProperty("os.arch"));
        fields.put("osVersion", System.getProperty("os.version"));
        fields.put("availableProcessors", Runtime.getRuntime().availableProcessors());
        fields.put("mods", modVersions());
        fields.put("shipWorldPresent", ValkyrienSkies.api().getServerShipWorld(server) != null);
        Evidence.record("server-started", fields);
    }

    private static Map<String, Object> modVersions() {
        Map<String, Object> versions = new LinkedHashMap<>();
        for (String modId : List.of("fabricloader", "fabric-api", "valkyrienskies", "voidcraft-issue5-smoke")) {
            versions.put(modId, FabricLoader.getInstance().getModContainer(modId)
                    .map(container -> container.getMetadata().getVersion().getFriendlyString())
                    .orElse(null));
        }
        return versions;
    }

    // ---------------------------------------------------------------------
    // Per-tick work
    // ---------------------------------------------------------------------

    /**
     * Physics-thread samples cross the boundary here and nowhere else: the
     * physics thread publishes immutable maps, the server thread writes them.
     */
    private static void drainPhysicsSamples() {
        List<Map<String, Object>> drained = new ArrayList<>();
        FORCE_PROBES.forEach((shipId, probe) -> probe.drainInto(drained));
        for (Map<String, Object> sample : drained) {
            Map<String, Object> fields = new LinkedHashMap<>(sample);
            fields.put("serverTick", serverTicks);
            fields.put("drainedOnThread", Thread.currentThread().getName());
            Evidence.record("physics-sample", fields);
        }
    }

    private void onEndServerTick(MinecraftServer server) {
        serverTicks++;
        drainPhysicsSamples();

        int interval = watchIntervalTicks;
        if (interval > 0 && serverTicks % interval == 0) {
            recordShipWorld(server, "watch");
        }
    }

    // ---------------------------------------------------------------------
    // Observation
    // ---------------------------------------------------------------------

    private static void recordShipWorld(MinecraftServer server, String label) {
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(server);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("label", label);
        fields.put("serverTick", serverTicks);
        fields.put("performance", performanceOf(server));
        if (shipWorld == null) {
            fields.put("shipWorldPresent", false);
            Evidence.record("ship-world", fields);
            return;
        }

        fields.put("shipWorldPresent", true);
        List<Long> loadedIds = new ArrayList<>();
        for (LoadedServerShip ship : shipWorld.getLoadedShips()) {
            loadedIds.add(ship.getId());
        }
        List<Object> ships = new ArrayList<>();
        for (Ship ship : shipWorld.getAllShips()) {
            Map<String, Object> snapshot = ShipSnapshot.of(ship, loadedIds.contains(ship.getId()));
            // Attachments live on the loaded view of a ship, so they are read
            // through the loaded collection rather than by casting whatever
            // allShips handed back. An unloaded ship legitimately has none.
            LoadedServerShip loaded = shipWorld.getLoadedShips().getById(ship.getId());
            snapshot.put("marker", loaded == null ? null : markerOf(loaded));
            snapshot.put("attachments", loaded == null ? null : attachmentClassesOf(loaded));
            ForceProbeAttachment probe = FORCE_PROBES.get(ship.getId());
            snapshot.put("physicsTicksObserved", probe == null ? null : probe.observedPhysicsTicks());
            ships.add(snapshot);
        }
        fields.put("allShipCount", ships.size());
        fields.put("loadedShipCount", loadedIds.size());
        fields.put("ships", ships);
        Evidence.record("ship-world", fields);
    }

    /**
     * The idle and simple-motion baseline Issue #5 asks for, sampled with every
     * ship-world observation so a number is always paired with the state the
     * server was in when it was taken.
     *
     * <p>ADR-0003's budgets assume a tick reserve underneath Minecraft and
     * Valkyrien Skies that nobody has measured. This does not measure gameplay
     * scale — the fixture is a 7x7 plate — but it does record what an idle
     * server and a server moving one small ship actually cost on this host.</p>
     */
    private static Map<String, Object> performanceOf(MinecraftServer server) {
        Map<String, Object> performance = new LinkedHashMap<>();
        performance.put("averageTickTimeMillis", (double) server.getAverageTickTime());

        // tickTimes holds the last 100 ticks in nanoseconds. Unfilled slots are
        // zero and would drag every percentile towards a tick that never ran.
        long[] samples = server.tickTimes.clone();
        List<Double> observed = new ArrayList<>(samples.length);
        for (long nanos : samples) {
            if (nanos > 0L) {
                observed.add(nanos / 1_000_000.0);
            }
        }
        observed.sort(Double::compare);
        performance.put("tickSamples", observed.size());
        performance.put("tickTimeP50Millis", percentile(observed, 0.50));
        performance.put("tickTimeP95Millis", percentile(observed, 0.95));
        performance.put("tickTimeMaxMillis", observed.isEmpty() ? null : observed.get(observed.size() - 1));

        Runtime runtime = Runtime.getRuntime();
        performance.put("heapUsedBytes", runtime.totalMemory() - runtime.freeMemory());
        performance.put("heapMaxBytes", runtime.maxMemory());
        performance.put("jvmUptimeMillis", ManagementFactory.getRuntimeMXBean().getUptime());
        performance.put("processCpuTimeNanos", processCpuTimeNanos());
        return performance;
    }

    private static Object percentile(List<Double> sorted, double fraction) {
        if (sorted.isEmpty()) {
            return null;
        }
        int index = (int) Math.min(sorted.size() - 1L, Math.round(fraction * (sorted.size() - 1)));
        return sorted.get(index);
    }

    /** Process CPU time, or null where the JVM does not expose it. */
    private static Object processCpuTimeNanos() {
        OperatingSystemMXBean operatingSystem = ManagementFactory.getOperatingSystemMXBean();
        if (operatingSystem instanceof com.sun.management.OperatingSystemMXBean extended) {
            return extended.getProcessCpuTime();
        }
        return null;
    }

    /**
     * The declared class of every attachment the ship is carrying.
     *
     * <p>Recorded alongside the marker because "the marker is absent" and "the
     * ship carries no attachments at all" are different findings, and only the
     * second one means attachment storage itself did not survive.</p>
     */
    private static List<Object> attachmentClassesOf(LoadedServerShip ship) {
        List<Object> classes = new ArrayList<>();
        for (Object attachment : ship.getAllAttachments()) {
            classes.add(attachment.getClass().getName());
        }
        return classes;
    }

    private static Object markerOf(LoadedServerShip ship) {
        ShipMarkerAttachment marker = ship.getAttachment(ShipMarkerAttachment.class);
        if (marker == null) {
            return null;
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("marker", marker.getMarker());
        record.put("stampedAtEpochMs", marker.getStampedAtEpochMs());
        record.put("stampedOnShipId", marker.getStampedOnShipId());
        return record;
    }

    // ---------------------------------------------------------------------
    // Operator command
    // ---------------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> buildCommand() {
        return Commands.literal("vcsmoke")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("mark")
                        .then(Commands.argument("label", StringArgumentType.word())
                                .executes(SmokeProbe::commandMark)))
                .then(Commands.literal("sample")
                        .then(Commands.argument("label", StringArgumentType.word())
                                .executes(SmokeProbe::commandSample)))
                .then(Commands.literal("watch")
                        .then(Commands.argument("ticks", IntegerArgumentType.integer(0, 1200))
                                .executes(SmokeProbe::commandWatch)))
                .then(Commands.literal("stamp")
                        .then(Commands.argument("shipId", LongArgumentType.longArg())
                                .then(Commands.argument("marker", StringArgumentType.word())
                                        .executes(SmokeProbe::commandStamp))))
                .then(Commands.literal("force")
                        .then(Commands.argument("shipId", LongArgumentType.longArg())
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("ticks",
                                                                        IntegerArgumentType.integer(1, 6000))
                                                                .then(Commands.argument("label",
                                                                                StringArgumentType.word())
                                                                        .executes(SmokeProbe::commandForce))))))))
                .then(Commands.literal("components")
                        .then(Commands.argument("shipId", LongArgumentType.longArg())
                                .then(Commands.argument("label", StringArgumentType.word())
                                        .executes(SmokeProbe::commandComponents))))
                .then(Commands.literal("connectivity")
                        .then(Commands.argument("x1", IntegerArgumentType.integer())
                                .then(Commands.argument("y1", IntegerArgumentType.integer())
                                        .then(Commands.argument("z1", IntegerArgumentType.integer())
                                                .then(Commands.argument("x2", IntegerArgumentType.integer())
                                                        .then(Commands.argument("y2", IntegerArgumentType.integer())
                                                                .then(Commands.argument("z2",
                                                                                IntegerArgumentType.integer())
                                                                        .then(Commands.argument("label",
                                                                                        StringArgumentType.word())
                                                                                .executes(
                                                                                        SmokeProbe::commandConnectivity
                                                                                )))))))));
    }

    private static int commandMark(CommandContext<CommandSourceStack> context) {
        String label = StringArgumentType.getString(context, "label");
        Evidence.record("mark", Evidence.fields(
                "label", label,
                "serverTick", serverTicks,
                "splitEventsTotal", SPLIT_EVENTS.get(),
                "mergeEventsTotal", MERGE_EVENTS.get(),
                "splitEventsSincePreviousMark", SPLIT_EVENTS_THIS_PHASE.getAndSet(0),
                "mergeEventsSincePreviousMark", MERGE_EVENTS_THIS_PHASE.getAndSet(0)));
        context.getSource().sendSuccess(() -> Component.literal("vcsmoke mark " + label), false);
        return 1;
    }

    /**
     * Reports the connectivity graph's own view of the ship's shipyard claim:
     * how many solid components it holds and how big each one is.
     *
     * <p>This is the question Issue #5 actually asks about splitting, and it is
     * not the same question as {@code isConnectedBySolid} between two corners.
     * A component census either shows one island becoming two or it does not.</p>
     */
    private static int commandComponents(CommandContext<CommandSourceStack> context) {
        long shipId = LongArgumentType.getLong(context, "shipId");
        String label = StringArgumentType.getString(context, "label");
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(context.getSource().getServer());
        Ship ship = shipWorld == null ? null : shipWorld.getAllShips().getById(shipId);

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("label", label);
        fields.put("shipId", shipId);
        if (ship == null) {
            fields.put("shipPresent", false);
            Evidence.record("solid-components", fields);
            context.getSource().sendFailure(Component.literal("vcsmoke: no ship " + shipId));
            return 0;
        }
        fields.put("shipPresent", true);
        String dimension = ship.getChunkClaimDimension();
        fields.put("dimension", dimension);

        // Connectivity is experimental and config-gated upstream. A harness that
        // crashed the server when it is unavailable would destroy the run it
        // exists to observe, so the failure is recorded as the observation.
        try {
            List<Object> roots = new ArrayList<>();
            for (Vector3ic root : shipWorld.getAllSolidComponentsFromClaim(dimension, ship.getChunkClaim())) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("root", Evidence.vector(root.x(), root.y(), root.z()));
                try {
                    entry.put("size", shipWorld.getSolidComponentSize(root.x(), root.y(), root.z(), dimension));
                } catch (RuntimeException failure) {
                    entry.put("sizeError", failure.toString());
                }
                roots.add(entry);
            }
            fields.put("solidComponentCount", roots.size());
            fields.put("solidComponents", roots);
        } catch (RuntimeException failure) {
            fields.put("solidComponentCount", null);
            fields.put("error", failure.toString());
        }
        Evidence.record("solid-components", fields);
        context.getSource().sendSuccess(() -> Component.literal("vcsmoke components " + label), false);
        return 1;
    }

    private static int commandSample(CommandContext<CommandSourceStack> context) {
        String label = StringArgumentType.getString(context, "label");
        recordShipWorld(context.getSource().getServer(), label);
        context.getSource().sendSuccess(() -> Component.literal("vcsmoke sample " + label), false);
        return 1;
    }

    private static int commandWatch(CommandContext<CommandSourceStack> context) {
        int ticks = IntegerArgumentType.getInteger(context, "ticks");
        watchIntervalTicks = ticks;
        Evidence.record("watch-interval", Evidence.fields("ticks", ticks));
        context.getSource().sendSuccess(() -> Component.literal("vcsmoke watch " + ticks), false);
        return 1;
    }

    private static int commandStamp(CommandContext<CommandSourceStack> context) {
        long shipId = LongArgumentType.getLong(context, "shipId");
        String markerText = StringArgumentType.getString(context, "marker");
        LoadedServerShip ship = loadedShip(context, shipId);
        if (ship == null) {
            return 0;
        }
        ShipMarkerAttachment marker = new ShipMarkerAttachment();
        marker.setMarker(markerText);
        marker.setStampedAtEpochMs(System.currentTimeMillis());
        marker.setStampedOnShipId(shipId);
        ship.setAttachment(marker);
        // Read back immediately. If the stamp is not visible on the same tick it
        // was written, the later "did it survive the restart" question is about
        // something else entirely.
        Evidence.record("ship-stamped", Evidence.fields(
                "shipId", shipId,
                "marker", markerText,
                "readBack", markerOf(ship),
                "attachments", attachmentClassesOf(ship)));
        context.getSource().sendSuccess(() -> Component.literal("vcsmoke stamp " + shipId), false);
        return 1;
    }

    private static int commandForce(CommandContext<CommandSourceStack> context) {
        long shipId = LongArgumentType.getLong(context, "shipId");
        LoadedServerShip ship = loadedShip(context, shipId);
        if (ship == null) {
            return 0;
        }
        Vector3d force = new Vector3d(
                DoubleArgumentType.getDouble(context, "x"),
                DoubleArgumentType.getDouble(context, "y"),
                DoubleArgumentType.getDouble(context, "z"));
        int ticks = IntegerArgumentType.getInteger(context, "ticks");
        String label = StringArgumentType.getString(context, "label");

        ForceProbeAttachment probe = ship.getAttachment(ForceProbeAttachment.class);
        if (probe == null) {
            probe = new ForceProbeAttachment();
            ship.setAttachment(probe);
        }
        FORCE_PROBES.put(shipId, probe);
        probe.scheduleBurst(label, force, ticks);

        Evidence.record("force-scheduled", Evidence.fields(
                "shipId", shipId,
                "label", label,
                "forceInWorld", Evidence.vector(force.x(), force.y(), force.z()),
                "physicsTicks", ticks,
                "scheduledOnThread", Thread.currentThread().getName()));
        context.getSource().sendSuccess(() -> Component.literal("vcsmoke force " + shipId + " " + label), false);
        return 1;
    }

    private static int commandConnectivity(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        String dimension = ValkyrienSkies.api().getDimensionId(level);
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(source.getServer());
        String label = StringArgumentType.getString(context, "label");

        int x1 = IntegerArgumentType.getInteger(context, "x1");
        int y1 = IntegerArgumentType.getInteger(context, "y1");
        int z1 = IntegerArgumentType.getInteger(context, "z1");
        int x2 = IntegerArgumentType.getInteger(context, "x2");
        int y2 = IntegerArgumentType.getInteger(context, "y2");
        int z2 = IntegerArgumentType.getInteger(context, "z2");

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("label", label);
        fields.put("dimension", dimension);
        fields.put("a", Evidence.vector(x1, y1, z1));
        fields.put("b", Evidence.vector(x2, y2, z2));
        if (shipWorld == null) {
            fields.put("shipWorldPresent", false);
            Evidence.record("connectivity", fields);
            return 0;
        }

        // Connectivity is an experimental, config-gated Valkyrien Skies feature.
        // A harness that crashed the server when it is off would destroy the run
        // it exists to observe, so the failure is recorded as the observation.
        try {
            ConnectionStatus solid = shipWorld.isConnectedBySolid(x1, y1, z1, x2, y2, z2, dimension);
            fields.put("connectedBySolid", solid.name());
        } catch (RuntimeException failure) {
            fields.put("connectedBySolid", null);
            fields.put("connectedBySolidError", failure.toString());
        }
        try {
            fields.put("isolatedSolidA", shipWorld.isIsolatedSolid(x1, y1, z1, dimension).name());
        } catch (RuntimeException failure) {
            fields.put("isolatedSolidAError", failure.toString());
        }
        try {
            fields.put("isolatedSolidB", shipWorld.isIsolatedSolid(x2, y2, z2, dimension).name());
        } catch (RuntimeException failure) {
            fields.put("isolatedSolidBError", failure.toString());
        }
        Evidence.record("connectivity", fields);
        source.sendSuccess(() -> Component.literal("vcsmoke connectivity " + label), false);
        return 1;
    }

    private static LoadedServerShip loadedShip(CommandContext<CommandSourceStack> context, long shipId) {
        ServerShipWorld shipWorld = ValkyrienSkies.api().getServerShipWorld(context.getSource().getServer());
        LoadedServerShip ship = shipWorld == null ? null : shipWorld.getLoadedShips().getById(shipId);
        if (ship == null) {
            Evidence.record("command-failed", Evidence.fields(
                    "reason", "no loaded ship with the requested id",
                    "shipId", shipId));
            context.getSource().sendFailure(Component.literal("vcsmoke: no loaded ship " + shipId));
        }
        return ship;
    }
}
