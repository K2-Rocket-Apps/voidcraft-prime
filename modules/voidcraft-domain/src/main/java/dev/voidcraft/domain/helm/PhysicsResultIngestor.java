package dev.voidcraft.domain.helm;

import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.model.helm.PhysicsIngestSummary;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.physics.PhysicsResultRejection;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Phase P1 driver that consumes {@link PropulsionSystem#generationOf} for ADR-0002 rule R6.
 *
 * <p>ADR-0014 D6 recorded that nothing consumed {@code ACTUATOR_GENERATION_STALE} yet. This is
 * that consumer: a result produced under an older actuator set is metered and discarded, and
 * never becomes the tick's presented kinematics. The other six rules use the same constants as
 * the Issue #2 executable model so a far-forward or replayed phys-tick cannot poison the
 * watermark. Watermarks are per ship and clear on the lifecycle fence.
 */
@CalledOn(ThreadRole.GAME)
public final class PhysicsResultIngestor {

    /**
     * A physics backend may run several steps between two server ticks; a jump beyond this is
     * treated as corrupt. Same bound as the Issue #2 executable model.
     */
    public static final long MAX_PHYS_TICK_JUMP = 4096L;

    /**
     * Absolute ceiling applied to every frame, including the first of an incarnation.
     */
    public static final long MAX_PLAUSIBLE_PHYS_TICK_INDEX = 1L << 40;

    /**
     * Consecutive strictly-increasing out-of-order rejections that reset a poisoned watermark.
     */
    public static final int OUT_OF_ORDER_RESET_THRESHOLD = 8;

    private final PropulsionSystem propulsion;
    private final Map<ShipKey, Watermark> watermarks = new LinkedHashMap<>();
    private boolean quiescing;

    /**
     * @param propulsion the live actuator-generation source
     */
    public PhysicsResultIngestor(PropulsionSystem propulsion) {
        this.propulsion = Objects.requireNonNull(propulsion, "propulsion");
    }

    /**
     * Marks the server as quiescing so further drains reject with {@code R1}.
     */
    public void beginQuiesce() {
        quiescing = true;
    }

    /**
     * Clears one ship's watermark, as a lifecycle fence does.
     *
     * @param ship the ship
     */
    public void fence(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        watermarks.remove(ship);
    }

    /**
     * The latest kinematics that passed every rejection rule for a ship.
     *
     * @param ship the ship
     * @return the sample, empty when none has been accepted this incarnation
     */
    public Optional<ShipKinematics> lastAccepted(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Watermark watermark = watermarks.get(ship);
        return watermark == null ? Optional.empty() : watermark.lastAccepted;
    }

    /**
     * The latest kinematics of the body itself: the newest result that passed every rule but R6, finite.
     *
     * <p>Issue #599 (ADR-0167 D5). R6 discards a result produced under an older actuator set, which is right for what
     * the result says the actuators did; but its pose and velocity are what the body is doing whatever the actuator
     * set, and a set that changes after P6 every tick (a fire taking a hit point off a thruster each tick, committed
     * in P8) made every result stale, so the Helm flew on the last velocity it had accepted, open-loop, for as long as
     * the change went on. This is what the Helm and propulsion bind to.
     *
     * @param ship the ship
     * @return the observation, empty when none has passed this incarnation
     */
    public Optional<ShipKinematics> lastObserved(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Watermark watermark = watermarks.get(ship);
        return watermark == null ? Optional.empty() : watermark.lastObserved;
    }

    /**
     * Drain one ship's result ring and apply R1–R7.
     *
     * @param ship the live incarnation
     * @param directory used to confirm {@code ACTIVE}
     * @param physics the port
     * @return delivered, dropped, and per-reason rejection counts
     */
    @CalledIn(TickPhase.P1_INGEST_PHYSICS_RESULTS)
    public PhysicsIngestSummary ingest(ShipHandle ship, ShipDirectory directory, ShipPhysicsPort physics) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(physics, "physics");
        Watermark watermark = watermarks.computeIfAbsent(ship.ship(), key -> new Watermark());
        Map<PhysicsResultRejection, Integer> rejected = new EnumMap<>(PhysicsResultRejection.class);
        int[] delivered = {0};
        PhysicsDrainSummary drain = physics.drainResults(ship, frame -> {
            Optional<PhysicsResultRejection> reason = evaluate(ship, directory, watermark, frame);
            if (reason.isEmpty() || reason.get() == PhysicsResultRejection.ACTUATOR_GENERATION_STALE) {
                observe(watermark, frame);
            }
            if (reason.isPresent()) {
                rejected.merge(reason.get(), 1, Integer::sum);
                if (reason.get() == PhysicsResultRejection.OUT_OF_ORDER) {
                    noteOutOfOrder(watermark, frame.physTickIndex());
                } else {
                    watermark.increasingRejectRun = 0;
                }
                return;
            }
            watermark.lastAcceptedPhysTick = frame.physTickIndex();
            watermark.lastAccepted = Optional.of(frame.kinematics());
            watermark.increasingRejectRun = 0;
            delivered[0]++;
        });
        return new PhysicsIngestSummary(delivered[0], drain.droppedBySupersession(), rejected);
    }

    private Optional<PhysicsResultRejection> evaluate(
            ShipHandle live, ShipDirectory directory, Watermark watermark, PhysicsResultFrame frame) {
        if (quiescing) {
            return Optional.of(PhysicsResultRejection.SERVER_QUIESCING);
        }
        var state = directory.stateOf(live.ship());
        if (!state.isAvailable() || state.orElseThrow() != ShipLifecycleState.ACTIVE) {
            return Optional.of(PhysicsResultRejection.SHIP_NOT_ACTIVE);
        }
        if (!frame.ship().equals(live)) {
            return Optional.of(PhysicsResultRejection.EPOCH_MISMATCH);
        }
        long physTick = frame.physTickIndex();
        if (physTick < 0L || physTick >= MAX_PLAUSIBLE_PHYS_TICK_INDEX) {
            return Optional.of(PhysicsResultRejection.IMPLAUSIBLE_TICK_INDEX);
        }
        if (physTick <= watermark.lastAcceptedPhysTick) {
            return Optional.of(PhysicsResultRejection.OUT_OF_ORDER);
        }
        if (watermark.lastAcceptedPhysTick >= 0L
                && physTick - watermark.lastAcceptedPhysTick > MAX_PHYS_TICK_JUMP) {
            return Optional.of(PhysicsResultRejection.IMPLAUSIBLE_TICK_INDEX);
        }
        ActuatorGeneration current = propulsion.generationOf(live.ship());
        if (current.isAfter(frame.generation())) {
            return Optional.of(PhysicsResultRejection.ACTUATOR_GENERATION_STALE);
        }
        if (nonFinite(frame.kinematics())) {
            return Optional.of(PhysicsResultRejection.NON_FINITE_VALUE);
        }
        return Optional.empty();
    }

    /** Keeps a result's kinematics as the body's latest observation when it is newer and finite (D5). */
    private static void observe(Watermark watermark, PhysicsResultFrame frame) {
        if (frame.physTickIndex() <= watermark.lastObservedPhysTick || nonFinite(frame.kinematics())) {
            return;
        }
        watermark.lastObservedPhysTick = frame.physTickIndex();
        watermark.lastObserved = Optional.of(frame.kinematics());
    }

    /**
     * Defense for R7. Ship API spatial types already refuse NaN at construction; this still
     * meters a non-finite observation if a future field or adapter path bypasses that.
     */
    static boolean nonFinite(ShipKinematics kinematics) {
        return !Double.isFinite(kinematics.mass().massKg())
                || !Double.isFinite(kinematics.linearVelocityMetresPerSecond().length())
                || !Double.isFinite(kinematics.angularVelocityRadiansPerSecond().length())
                || !Double.isFinite(kinematics.frame().worldAnchor().x())
                || !Double.isFinite(kinematics.frame().worldAnchor().y())
                || !Double.isFinite(kinematics.frame().worldAnchor().z())
                || !Double.isFinite(kinematics.momentOfInertia().ixx());
    }

    private static void noteOutOfOrder(Watermark watermark, long physTickIndex) {
        if (watermark.increasingRejectRun == 0 || physTickIndex <= watermark.rejectRunLast) {
            watermark.increasingRejectRun = 1;
            watermark.rejectRunFirst = physTickIndex;
            watermark.rejectRunLast = physTickIndex;
            return;
        }
        watermark.increasingRejectRun++;
        watermark.rejectRunLast = physTickIndex;
        if (watermark.increasingRejectRun >= OUT_OF_ORDER_RESET_THRESHOLD) {
            watermark.lastAcceptedPhysTick = Math.max(-1L, watermark.rejectRunFirst - 1L);
            watermark.increasingRejectRun = 0;
        }
    }

    private static final class Watermark {
        private long lastAcceptedPhysTick = -1L;
        private int increasingRejectRun;
        private long rejectRunFirst = -1L;
        private long rejectRunLast = -1L;
        private Optional<ShipKinematics> lastAccepted = Optional.empty();
        private long lastObservedPhysTick = -1L;
        private Optional<ShipKinematics> lastObserved = Optional.empty();
    }
}
