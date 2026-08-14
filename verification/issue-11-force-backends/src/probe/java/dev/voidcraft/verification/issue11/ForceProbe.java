package dev.voidcraft.verification.issue11;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.ForceExperimentAnalysis;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.CadenceResult;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.ComChangeResult;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.KinematicSample;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.OffCenterResult;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.TranslateResult;
import dev.voidcraft.model.physics.ForceExperimentAnalysis.UnitsResult;
import dev.voidcraft.model.physics.PhysicsForceSnapshot;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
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
import net.minecraft.server.MinecraftServer;

/**
 * Server half of the Issue #11 force/torque/backend probe.
 *
 * <p>It runs the real {@code VsShipAdapter} against a real dedicated server and drives wrenches
 * through {@code ShipPhysicsPort}. Clients may observe; they never command force. The scenario
 * driver starts the suite with {@code /vcforce start-suite}; a tick-driven sequencer then runs
 * every required experiment so the shell is not the thing deciding when a centre of mass has
 * moved or a result ring has overflowed.
 *
 * <p>It registers no gameplay content. Individual {@code /vcforce} commands exist so a failed
 * suite can be reproduced by hand; the committed evidence is produced by {@code start-suite}.
 */
public final class ForceProbe implements ModInitializer {

    private static final int ARM_TICKS = 80;
    private static final int TIMING_ACTUATORS = 64;
    private static final int MAX_INDEX_BATCHES = 512;
    private static final int MAX_TRIM_MUTATIONS = 9;
    private static final double LIFT_MASS_FACTOR = 12.0;
    private static final double HORIZONTAL_MASS_FACTOR = 2.0;
    private static final double EXCESSIVE_FORCE_NEWTONS = 1.0e12;
    private static final ModelVector OFF_CENTER_FORCE = new ModelVector(0, 0, -20_000);
    private static final ModelVector OFF_CENTER_ARM = new ModelVector(4, 0, 0);
    private static final int RING_CAPACITY = 8;

    private static volatile VsShipAdapter adapter;
    private static final AtomicLong ticks = new AtomicLong();
    private static final AtomicInteger drainPause = new AtomicInteger();
    private static final AtomicInteger drained = new AtomicInteger();
    private static final AtomicInteger dropped = new AtomicInteger();
    private static final AtomicLong nextPlanId = new AtomicLong(1L);

    private static volatile Wrench heldWrench = Wrench.ZERO;
    private static volatile WorldVector heldWorldForce;
    private static volatile double heldLiftNewtons;
    private static volatile double measuredMassKg = Double.NaN;
    private static volatile double unitsCommandedNewtons;
    private static volatile ModelVector lastForce = OFF_CENTER_FORCE;
    private static volatile ModelPoint lastAt = ModelPoint.ORIGIN;
    private static volatile double expectedTorqueY;
    private static volatile double torqueBeforeTrim;

    private static volatile SuitePhase phase = SuitePhase.IDLE;
    private static int phaseTicks;
    private static String experimentName = "";
    private static final List<KinematicSample> samples = new ArrayList<>();
    private static ModelPoint comBefore = ModelPoint.ORIGIN;
    private static double diagnosticPeak;
    private static double wrenchPeak;
    private static int overflowDroppedAtBegin;
    private static int overflowDelivered;

    private enum SuitePhase {
        IDLE(0),
        WAIT_KINEMATICS(600),
        CADENCE(100),
        SLEEP_OBSERVE(200),
        SLEEP_WAKE(40),
        UNITS(60),
        TRANSLATE(60),
        IDLE_BEFORE_TORQUE(20),
        OFF_CENTER(60),
        IDLE_BEFORE_DIAGNOSTIC(20),
        DIAGNOSTIC(60),
        IDLE_BETWEEN_DIAGNOSTIC(40),
        DIAGNOSTIC_WRENCH(60),
        TRIM_AND_WAIT(80),
        TRIM_APPLY(60),
        OVERFLOW_FILL(80),
        OVERFLOW_DRAIN(20),
        EXCESSIVE(40),
        DONE(0);

        final int durationTicks;

        SuitePhase(int durationTicks) {
            this.durationTicks = durationTicks;
        }
    }

    @Override
    public void onInitialize() {
        Evidence.record("probe-initialised", Evidence.fields(
                "source", Evidence.source(),
                "evidenceFile", Evidence.file().toString()));

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            adapter = VsShipAdapter.attachTo(server);
            Evidence.record("adapter-attached", Evidence.fields("levels", countLevels(server)));
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> Evidence.record("server-stopping",
                Evidence.fields("ticks", ticks.get(), "writeFailures", Evidence.writeFailures())));

        ServerTickEvents.END_SERVER_TICK.register(this::driveTick);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) ->
                dispatcher.register(Commands.literal("vcforce")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("status").executes(ForceProbe::commandStatus))
                        .then(Commands.literal("idle").executes(context -> {
                            idle();
                            return 1;
                        }))
                        .then(Commands.literal("arm").executes(ForceProbe::commandArm))
                        .then(Commands.literal("invalid").executes(ForceProbe::commandInvalid))
                        .then(Commands.literal("timing").executes(ForceProbe::commandTiming))
                        .then(Commands.literal("start-suite").executes(ForceProbe::commandStartSuite))
                        .then(Commands.literal("document")
                                .then(Commands.literal("unload-absent")
                                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                                .executes(ctx -> commandDocument(ctx, "unload-absent"))))
                                .then(Commands.literal("split-absent")
                                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                                .executes(ctx -> commandDocument(ctx, "split-absent")))))
                        .then(Commands.literal("hold-world")
                                .then(Commands.argument("fx", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("fy", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("fz", DoubleArgumentType.doubleArg())
                                                        .executes(ForceProbe::commandHoldWorld)))))
                        .then(Commands.literal("force-at")
                                .then(Commands.argument("ax", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("ay", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("az", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("fx",
                                                                DoubleArgumentType.doubleArg())
                                                                .then(Commands.argument("fy",
                                                                        DoubleArgumentType.doubleArg())
                                                                        .then(Commands.argument("fz",
                                                                                DoubleArgumentType.doubleArg())
                                                                                .executes(
                                                                                        ForceProbe::commandForceAt
                                                                                ))))))))));
    }

    private static int countLevels(MinecraftServer server) {
        int levels = 0;
        for (var ignored : server.getAllLevels()) {
            levels++;
        }
        return levels;
    }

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
                    var summary = current.physics().drainResults(ship, frame -> drained.incrementAndGet());
                    dropped.addAndGet(summary.droppedBySupersession());
                    overflowDelivered += summary.delivered();
                }
                current.physics().publish(new ActuatorFrame(
                        ship,
                        current.nextFrameVersion(),
                        current.tick(),
                        ActuatorGeneration.INITIAL,
                        wrenchFor(current, ship)));
            }
            if (tick % 40L == 0L) {
                recordStatus();
            }
            advanceSuite(current);
        } catch (RuntimeException failure) {
            Evidence.record("tick-failed", Evidence.fields(
                    "tick", tick,
                    "exception", failure.getClass().getName(),
                    "message", String.valueOf(failure.getMessage())));
        }
    }

    private static Wrench wrenchFor(VsShipAdapter current, ShipHandle ship) {
        ShipResult<ShipKinematics> kinematics = current.state().kinematicsOf(ship);
        if (heldWorldForce != null) {
            if (!kinematics.isAvailable()) {
                return heldWrench;
            }
            ModelVector shipForce = kinematics.orElseThrow().frame().toModel(heldWorldForce);
            return new Wrench(shipForce, ModelVector.ZERO);
        }
        Wrench wrench = heldWrench;
        if (heldLiftNewtons != 0.0 && kinematics.isAvailable()) {
            ModelVector lift = kinematics.orElseThrow().frame()
                    .toModel(new WorldVector(0, heldLiftNewtons, 0));
            wrench = wrench.plus(new Wrench(lift, ModelVector.ZERO));
        }
        return wrench;
    }

    private static void idle() {
        heldWrench = Wrench.ZERO;
        heldWorldForce = null;
        heldLiftNewtons = 0.0;
        VsShipAdapter current = adapter;
        if (current != null) {
            current.clearDiagnosticForceAt();
        }
    }

    private static double massOrFallback() {
        return Double.isFinite(measuredMassKg) && measuredMassKg > 0.0 ? measuredMassKg : 50_000.0;
    }

    private static double liftForceNewtons() {
        return massOrFallback() * LIFT_MASS_FACTOR;
    }

    private static double horizontalForceNewtons() {
        return massOrFallback() * HORIZONTAL_MASS_FACTOR;
    }

    private static int commandArm(CommandContext<CommandSourceStack> context) {
        drainPause.set(ARM_TICKS);
        Evidence.record("armed", Evidence.fields("pausedTicks", ARM_TICKS));
        context.getSource().sendSuccess(() -> Component.literal("vcforce armed"), false);
        return 1;
    }

    private static int commandStatus(CommandContext<CommandSourceStack> context) {
        int active = recordStatus();
        context.getSource().sendSuccess(
                () -> Component.literal("vcforce status activeShips=" + active
                        + " phase=" + phase), false);
        return active;
    }

    private static int recordStatus() {
        VsShipAdapter current = adapter;
        if (current == null) {
            return 0;
        }
        int active = current.directory().activeShips().size();
        Evidence.record("status", Evidence.fields(
                "activeShips", active,
                "ticks", ticks.get(),
                "physicsFramesDrained", drained.get(),
                "physicsFramesDropped", dropped.get(),
                "phase", phase.name()));
        return active;
    }

    private static int commandHoldWorld(CommandContext<CommandSourceStack> context) {
        heldWorldForce = new WorldVector(
                DoubleArgumentType.getDouble(context, "fx"),
                DoubleArgumentType.getDouble(context, "fy"),
                DoubleArgumentType.getDouble(context, "fz"));
        heldWrench = Wrench.ZERO;
        return 1;
    }

    private static int commandForceAt(CommandContext<CommandSourceStack> context) {
        VsShipAdapter current = adapter;
        ShipHandle ship = firstActive(current);
        if (current == null || ship == null) {
            return 0;
        }
        ModelPoint at = new ModelPoint(
                DoubleArgumentType.getDouble(context, "ax"),
                DoubleArgumentType.getDouble(context, "ay"),
                DoubleArgumentType.getDouble(context, "az"));
        ModelVector force = new ModelVector(
                DoubleArgumentType.getDouble(context, "fx"),
                DoubleArgumentType.getDouble(context, "fy"),
                DoubleArgumentType.getDouble(context, "fz"));
        applyForceAt(current, ship, force, at);
        return 1;
    }

    private static int commandInvalid(CommandContext<CommandSourceStack> context) {
        recordInvalid();
        return 1;
    }

    private static int commandTiming(CommandContext<CommandSourceStack> context) {
        recordTiming();
        return 1;
    }

    private static int commandDocument(CommandContext<CommandSourceStack> context, String name) {
        String reason = StringArgumentType.getString(context, "reason");
        recordDocument(name, reason);
        return 1;
    }

    private static int commandStartSuite(CommandContext<CommandSourceStack> context) {
        if (phase != SuitePhase.IDLE && phase != SuitePhase.DONE) {
            context.getSource().sendSuccess(() -> Component.literal("vcforce suite already running"),
                    false);
            return 0;
        }
        enterPhase(SuitePhase.WAIT_KINEMATICS);
        context.getSource().sendSuccess(() -> Component.literal("vcforce suite started"), false);
        return 1;
    }

    private static void advanceSuite(VsShipAdapter current) {
        if (phase == SuitePhase.IDLE || phase == SuitePhase.DONE) {
            return;
        }
        ShipHandle ship = firstActive(current);
        if (phase != SuitePhase.WAIT_KINEMATICS) {
            if (ship != null) {
                sample(current, ship);
            }
        }
        phaseTicks++;
        if (phase == SuitePhase.WAIT_KINEMATICS) {
            if (ship != null && kinematicsReady(current, ship)) {
                recordImmediateExperiments(current, ship);
                enterPhase(SuitePhase.CADENCE);
            } else if (phaseTicks >= phase.durationTicks) {
                recordImmediateExperiments(current, ship);
                enterPhase(SuitePhase.CADENCE);
            }
            return;
        }
        if (phaseTicks < phase.durationTicks) {
            return;
        }
        concludeCurrent(current, ship);
        enterPhase(nextPhase(phase));
    }

    private static boolean kinematicsReady(VsShipAdapter current, ShipHandle ship) {
        return current.state().kinematicsOf(ship).isAvailable()
                && current.lastPhysicsSnapshot(ship).isPresent();
    }

    private static SuitePhase nextPhase(SuitePhase current) {
        return switch (current) {
            case WAIT_KINEMATICS -> SuitePhase.CADENCE;
            case CADENCE -> SuitePhase.SLEEP_OBSERVE;
            case SLEEP_OBSERVE -> SuitePhase.SLEEP_WAKE;
            case SLEEP_WAKE -> SuitePhase.UNITS;
            case UNITS -> SuitePhase.TRANSLATE;
            case TRANSLATE -> SuitePhase.IDLE_BEFORE_TORQUE;
            case IDLE_BEFORE_TORQUE -> SuitePhase.OFF_CENTER;
            case OFF_CENTER -> SuitePhase.IDLE_BEFORE_DIAGNOSTIC;
            case IDLE_BEFORE_DIAGNOSTIC -> SuitePhase.DIAGNOSTIC;
            case DIAGNOSTIC -> SuitePhase.IDLE_BETWEEN_DIAGNOSTIC;
            case IDLE_BETWEEN_DIAGNOSTIC -> SuitePhase.DIAGNOSTIC_WRENCH;
            case DIAGNOSTIC_WRENCH -> SuitePhase.TRIM_AND_WAIT;
            case TRIM_AND_WAIT -> SuitePhase.TRIM_APPLY;
            case TRIM_APPLY -> SuitePhase.OVERFLOW_FILL;
            case OVERFLOW_FILL -> SuitePhase.OVERFLOW_DRAIN;
            case OVERFLOW_DRAIN -> SuitePhase.EXCESSIVE;
            case EXCESSIVE, DONE, IDLE -> SuitePhase.DONE;
        };
    }

    private static void enterPhase(SuitePhase next) {
        VsShipAdapter current = adapter;
        ShipHandle ship = firstActive(current);
        phase = next;
        phaseTicks = 0;
        Evidence.record("suite-phase", Evidence.fields("phase", next.name()));
        switch (next) {
            case CADENCE -> {
                idle();
                begin("cadence");
            }
            case SLEEP_OBSERVE -> {
                idle();
                begin("sleep-wake");
            }
            case SLEEP_WAKE -> holdWorld(horizontalForceNewtons(), liftForceNewtons(), 0);
            case UNITS -> {
                idle();
                begin("units");
                unitsCommandedNewtons = horizontalForceNewtons();
                holdWorld(unitsCommandedNewtons, liftForceNewtons(), 0);
            }
            case TRANSLATE -> begin("translate-no-yaw");
            case IDLE_BEFORE_TORQUE, IDLE_BEFORE_DIAGNOSTIC -> idle();
            case IDLE_BETWEEN_DIAGNOSTIC -> {
                heldLiftNewtons = liftForceNewtons();
                heldWrench = Wrench.ZERO;
                heldWorldForce = null;
                if (current != null) {
                    current.clearDiagnosticForceAt();
                }
            }
            case OFF_CENTER -> {
                begin("off-center");
                heldLiftNewtons = liftForceNewtons();
                if (current != null && ship != null) {
                    applyOffCenter(current, ship);
                }
            }
            case DIAGNOSTIC -> {
                begin("diagnostic-force-at");
                diagnosticPeak = 0.0;
                wrenchPeak = 0.0;
                heldLiftNewtons = liftForceNewtons();
                heldWrench = Wrench.ZERO;
                heldWorldForce = null;
                if (current != null) {
                    current.armDiagnosticForceAt(lastForce, lastAt);
                }
            }
            case DIAGNOSTIC_WRENCH -> {
                samples.clear();
                heldLiftNewtons = liftForceNewtons();
                if (current != null) {
                    current.clearDiagnosticForceAt();
                    if (ship != null) {
                        applyForceAt(current, ship, lastForce, lastAt);
                    }
                }
            }
            case TRIM_AND_WAIT -> {
                begin("com-change");
                torqueBeforeTrim = expectedTorqueY;
                if (current != null && ship != null) {
                    comBefore = centreOfMass(current, ship);
                    trimPad(current, ship);
                }
                idle();
            }
            case TRIM_APPLY -> {
                samples.clear();
                heldLiftNewtons = liftForceNewtons();
                if (current != null && ship != null) {
                    applyForceAt(current, ship, lastForce, lastAt);
                }
            }
            case OVERFLOW_FILL -> {
                begin("overflow");
                idle();
                overflowDroppedAtBegin = dropped.get();
                overflowDelivered = 0;
                drainPause.set(ARM_TICKS);
            }
            case EXCESSIVE -> {
                begin("excessive");
                holdWorld(EXCESSIVE_FORCE_NEWTONS, 0, 0);
            }
            case DONE -> {
                idle();
                Evidence.record("suite-complete", Evidence.fields("ticks", ticks.get()));
            }
            default -> {
            }
        }
    }

    private static void concludeCurrent(VsShipAdapter current, ShipHandle ship) {
        switch (phase) {
            case CADENCE -> recordCadence();
            case SLEEP_WAKE -> recordSleepWake();
            case UNITS -> recordUnits();
            case TRANSLATE -> recordTranslate();
            case OFF_CENTER -> recordOffCenter();
            case DIAGNOSTIC -> diagnosticPeak = ForceExperimentAnalysis.signedYawPeak(List.copyOf(samples));
            case DIAGNOSTIC_WRENCH -> {
                wrenchPeak = ForceExperimentAnalysis.signedYawPeak(List.copyOf(samples));
                recordDiagnostic();
            }
            case TRIM_APPLY -> {
                recordComChange(current, ship);
                recordDocument("split-absent", "vs-2.4.11-emits-no-split");
            }
            case OVERFLOW_DRAIN -> recordOverflow();
            case EXCESSIVE -> recordExcessive();
            default -> {
            }
        }
    }

    private static void recordImmediateExperiments(VsShipAdapter current, ShipHandle ship) {
        recordInvalid();
        recordDocument("unload-absent", "server-does-not-unload");
        recordInertia(current, ship);
        recordTiming();
    }

    private static void begin(String name) {
        experimentName = name;
        samples.clear();
        Evidence.record("experiment-begin", Evidence.fields("name", name));
    }

    private static void sample(VsShipAdapter current, ShipHandle ship) {
        ShipResult<ShipKinematics> kinematics = current.state().kinematicsOf(ship);
        Optional<PhysicsForceSnapshot> snapshot = current.lastPhysicsSnapshot(ship);
        boolean finite = kinematics.isAvailable();
        double delta = current.lastPhysTickDeltaSeconds();
        double mass = Double.NaN;
        double vx = 0;
        double vy = 0;
        double vz = 0;
        double linear = 0;
        double angular = 0;
        double shipYaw = 0;
        double comX = 0;
        double comY = 0;
        double comZ = 0;
        double bodyX = 0;
        double bodyY = 0;
        double bodyZ = 0;
        double trace = Double.NaN;
        boolean sleeping = false;
        long physIndex = 0L;
        if (finite) {
            ShipKinematics view = kinematics.orElseThrow();
            WorldVector linearV = view.linearVelocityMetresPerSecond();
            WorldVector angularV = view.angularVelocityRadiansPerSecond();
            vx = linearV.x();
            vy = linearV.y();
            vz = linearV.z();
            linear = linearV.length();
            angular = angularV.length();
            shipYaw = view.frame().toModel(angularV).y();
            MassProperties massProps = view.mass();
            mass = massProps.massKg();
            comX = massProps.centreOfMassInModel().x();
            comY = massProps.centreOfMassInModel().y();
            comZ = massProps.centreOfMassInModel().z();
            physIndex = view.physTickIndex();
            measuredMassKg = mass;
        }
        if (snapshot.isPresent()) {
            PhysicsForceSnapshot snap = snapshot.get();
            if (!Double.isFinite(mass)) {
                mass = snap.massKg();
            }
            comX = snap.experimentalCentreOfMassInModel().x();
            comY = snap.experimentalCentreOfMassInModel().y();
            comZ = snap.experimentalCentreOfMassInModel().z();
            bodyX = snap.bodyOriginInModel().x();
            bodyY = snap.bodyOriginInModel().y();
            bodyZ = snap.bodyOriginInModel().z();
            trace = snap.momentOfInertia().trace();
            sleeping = snap.sleeping();
            if (Double.isFinite(snap.physTickDeltaSeconds())) {
                delta = snap.physTickDeltaSeconds();
            }
            if (physIndex == 0L) {
                physIndex = snap.physTickIndex();
            }
        }
        samples.add(new KinematicSample(
                ticks.get(),
                delta,
                physIndex,
                Double.isFinite(mass) ? mass : 1.0,
                vx, vy, vz,
                linear,
                angular,
                shipYaw,
                comX, comY, comZ,
                bodyX, bodyY, bodyZ,
                Double.isFinite(trace) ? trace : 0.0,
                sleeping,
                finite));
    }

    private static void holdWorld(double fx, double fy, double fz) {
        heldWorldForce = new WorldVector(fx, fy, fz);
        heldWrench = Wrench.ZERO;
        heldLiftNewtons = 0.0;
    }

    private static void applyOffCenter(VsShipAdapter current, ShipHandle ship) {
        ModelPoint com = centreOfMass(current, ship);
        ModelPoint at = com.plus(OFF_CENTER_ARM);
        applyForceAt(current, ship, OFF_CENTER_FORCE, at);
    }

    private static void applyForceAt(
            VsShipAdapter current, ShipHandle ship, ModelVector force, ModelPoint at) {
        ModelPoint com = centreOfMass(current, ship);
        Wrench wrench = Wrench.fromForceAt(force, at, com);
        lastForce = force;
        lastAt = at;
        expectedTorqueY = wrench.torqueNewtonMetres().y();
        heldWrench = wrench;
        heldWorldForce = null;
        Evidence.record("force-at", Evidence.fields(
                "application", Evidence.vector(at.x(), at.y(), at.z()),
                "force", Evidence.vector(force.x(), force.y(), force.z()),
                "centreOfMass", Evidence.vector(com.x(), com.y(), com.z()),
                "expectedTorqueY", expectedTorqueY));
    }

    private static ModelPoint centreOfMass(VsShipAdapter current, ShipHandle ship) {
        ShipResult<ShipKinematics> kinematics = current.state().kinematicsOf(ship);
        if (kinematics.isAvailable()) {
            return kinematics.orElseThrow().mass().centreOfMassInModel();
        }
        return current.lastPhysicsSnapshot(ship)
                .map(PhysicsForceSnapshot::experimentalCentreOfMassInModel)
                .orElse(ModelPoint.ORIGIN);
    }

    private static void recordCadence() {
        CadenceResult result = ForceExperimentAnalysis.cadence(List.copyOf(samples));
        recordResult("cadence",
                "physPerServerTick", result.physPerServerTick(),
                "meanDeltaSeconds", result.meanDeltaSeconds());
    }

    private static void recordUnits() {
        UnitsResult result = ForceExperimentAnalysis.units(List.copyOf(samples), unitsCommandedNewtons);
        recordResult("units",
                "commandedForceNewtons", result.commandedForceNewtons(),
                "massKg", result.massKg(),
                "ratio", result.ratio());
    }

    private static void recordTranslate() {
        TranslateResult result = ForceExperimentAnalysis.translate(List.copyOf(samples));
        recordResult("translate-no-yaw",
                "peakLinearSpeed", result.peakLinearSpeed(),
                "peakAngularSpeed", result.peakAngularSpeed(),
                "startAngularSpeed", result.startAngularSpeed(),
                "angularGrowth", result.angularGrowth(),
                "signedYawDelta", result.signedYawDelta());
    }

    private static void recordOffCenter() {
        OffCenterResult result = ForceExperimentAnalysis.offCenter(List.copyOf(samples), expectedTorqueY);
        recordResult("off-center",
                "expectedTorqueY", result.expectedTorqueY(),
                "peakAngularSpeed", result.peakAngularSpeed(),
                "angularGrowth", result.angularGrowth(),
                "angularSign", result.angularSign());
    }

    private static void recordSleepWake() {
        List<KinematicSample> window = List.copyOf(samples);
        recordResult("sleep-wake",
                "wasSleeping", ForceExperimentAnalysis.wasSleeping(window),
                "woke", ForceExperimentAnalysis.woke(window));
    }

    private static void recordComChange(VsShipAdapter current, ShipHandle ship) {
        ModelPoint after = ship == null || current == null
                ? comBefore
                : centreOfMass(current, ship);
        ComChangeResult result = ForceExperimentAnalysis.comChange(comBefore, after);
        double torqueAfter = Wrench.fromForceAt(lastForce, lastAt, after).torqueNewtonMetres().y();
        OffCenterResult live = ForceExperimentAnalysis.offCenter(List.copyOf(samples), torqueAfter);
        recordResult("com-change",
                "comShiftMetres", result.comShiftMetres(),
                "torqueBefore", torqueBeforeTrim,
                "torqueAfter", torqueAfter,
                "peakAngularAfter", live.peakAngularSpeed(),
                "angularSignAfter", live.angularSign());
    }

    private static void recordOverflow() {
        recordResult("overflow",
                "dropped", (double) Math.max(0, dropped.get() - overflowDroppedAtBegin),
                "delivered", (double) overflowDelivered,
                "ringCapacity", (double) RING_CAPACITY);
    }

    private static void recordExcessive() {
        recordResult("excessive",
                "kinematicsFinite", ForceExperimentAnalysis.kinematicsFinite(List.copyOf(samples)),
                "forceNewtons", EXCESSIVE_FORCE_NEWTONS);
    }

    private static void recordDiagnostic() {
        recordResult("diagnostic-force-at",
                "agreesWithWrench", ForceExperimentAnalysis.diagnosticAgrees(diagnosticPeak, wrenchPeak),
                "diagnosticPeakAngular", diagnosticPeak,
                "wrenchPeakAngular", wrenchPeak);
    }

    private static void recordInvalid() {
        boolean nanRefused = false;
        boolean infinityRefused = false;
        try {
            new Wrench(new ModelVector(Double.NaN, 0, 0), ModelVector.ZERO);
        } catch (IllegalArgumentException ignored) {
            nanRefused = true;
        }
        try {
            new Wrench(new ModelVector(Double.POSITIVE_INFINITY, 0, 0), ModelVector.ZERO);
        } catch (IllegalArgumentException ignored) {
            infinityRefused = true;
        }
        recordResult("invalid",
                "refused", nanRefused && infinityRefused,
                "kind", "NaN+Infinity");
    }

    private static void recordDocument(String name, String reason) {
        recordResult(name, "documented", true, "reason", reason);
    }

    private static void recordInertia(VsShipAdapter current, ShipHandle ship) {
        double trace = 0.0;
        boolean disagrees = false;
        if (current != null && ship != null) {
            Optional<PhysicsForceSnapshot> snapshot = current.lastPhysicsSnapshot(ship);
            if (snapshot.isPresent()) {
                PhysicsForceSnapshot snap = snapshot.get();
                trace = snap.momentOfInertia().trace();
                disagrees = snap.experimentalCentreOfMassInModel()
                        .minus(snap.bodyOriginInModel())
                        .length() > 0.05;
            }
        }
        recordResult("inertia",
                "trace", trace,
                "comDisagreesWithBodyOrigin", disagrees);
    }

    private static void recordTiming() {
        VsShipAdapter current = adapter;
        ShipHandle ship = firstActive(current);
        ModelPoint centre = ModelPoint.ORIGIN;
        if (current != null && ship != null) {
            centre = centreOfMass(current, ship);
        }
        long composeBefore = System.nanoTime();
        Wrench net = Wrench.ZERO;
        for (int index = 0; index < TIMING_ACTUATORS; index++) {
            net = net.plus(Wrench.fromForceAt(
                    new ModelVector(0, 0, -1000),
                    centre.plus(new ModelVector(index, 0, 0)),
                    centre));
        }
        long composeNanos = System.nanoTime() - composeBefore;
        long publishNanos = 0L;
        long drainNanos = 0L;
        if (current != null && ship != null) {
            long publishBefore = System.nanoTime();
            current.physics().publish(new ActuatorFrame(
                    ship,
                    current.nextFrameVersion(),
                    current.tick(),
                    ActuatorGeneration.INITIAL,
                    net));
            publishNanos = System.nanoTime() - publishBefore;
            long drainBefore = System.nanoTime();
            current.physics().drainResults(ship, frame -> {
            });
            drainNanos = System.nanoTime() - drainBefore;
        }
        recordResult("timing",
                "composeNanos", (double) composeNanos,
                "publishNanos", (double) publishNanos,
                "drainNanos", (double) drainNanos,
                "actuatorCount", (double) TIMING_ACTUATORS);
    }

    private static void trimPad(VsShipAdapter current, ShipHandle ship) {
        ShipResult<BlockRegion> extent = current.blocks().extentOf(ship);
        if (!extent.isAvailable()) {
            Evidence.record("trim-refused", Evidence.fields(
                    "code", extent.fault().orElseThrow().code().name()));
            return;
        }
        BlockRegion region = extent.orElseThrow();
        int spanX = region.max().x() - region.min().x() + 1;
        int spanZ = region.max().z() - region.min().z() + 1;
        boolean trimX = spanX >= spanZ;
        int cutX = region.max().x() - 2;
        int cutZ = region.max().z() - 2;
        List<BlockMutation> mutations = new ArrayList<>();
        long budget = current.blocks().maxSampleRegionCells();
        long spanY = (long) region.max().y() - region.min().y() + 1L;
        long spanZCells = (long) region.max().z() - region.min().z() + 1L;
        int thickness = (int) Math.max(1L, Math.min(Integer.MAX_VALUE,
                budget / Math.max(1L, spanY * spanZCells)));
        int batches = 0;
        for (int x = region.min().x();
                x <= region.max().x() && batches < MAX_INDEX_BATCHES
                        && mutations.size() < MAX_TRIM_MUTATIONS;
                x += thickness) {
            int lastX = Math.min(region.max().x(), x + thickness - 1);
            BlockRegion slab = BlockRegion.between(
                    new BlockCell(x, region.min().y(), region.min().z()),
                    new BlockCell(lastX, region.max().y(), region.max().z()));
            ShipResult<List<BlockSample>> sampled = current.blocks().sampleRegion(ship, slab);
            batches++;
            if (!sampled.isAvailable()) {
                continue;
            }
            for (BlockSample sample : sampled.orElseThrow()) {
                if (!sample.solid()) {
                    continue;
                }
                BlockCell cell = sample.cell();
                boolean onPad = trimX ? cell.x() >= cutX : cell.z() >= cutZ;
                if (onPad) {
                    mutations.add(new BlockMutation.RemoveBlock(cell));
                    if (mutations.size() >= MAX_TRIM_MUTATIONS) {
                        break;
                    }
                }
            }
        }
        if (mutations.isEmpty()) {
            Evidence.record("trim-empty", Evidence.fields("extentCells", region.cellCount()));
            return;
        }
        ShipResult<?> committed = current.blocks().commit(new BlockMutationPlan(
                ship, new PlanId(nextPlanId.getAndIncrement()), List.copyOf(mutations)));
        Evidence.record("trimmed", Evidence.fields(
                "mutations", mutations.size(),
                "available", committed.isAvailable(),
                "trimAxis", trimX ? "x" : "z"));
    }

    private static void recordResult(String name, Object... keysAndValues) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("name", name);
        fields.putAll(Evidence.fields(keysAndValues));
        Evidence.record("experiment-result", fields);
    }

    private static ShipHandle firstActive(VsShipAdapter current) {
        if (current == null) {
            return null;
        }
        for (ShipHandle ship : current.directory().activeShips()) {
            return ship;
        }
        return null;
    }
}
