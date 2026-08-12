package dev.voidcraft.domain.bridge;

import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One ship's whole cross-thread surface: the command slot, the result ring, and the lifecycle fence
 * that replaces both of them at once.
 *
 * <p>ADR-0002 Decision D3 requires the fence to be "a single atomic transition that the physics side
 * observes through the same release/acquire edge". That is why the mailbox and the ring are not
 * fields of this class but components of an {@link Incarnation} held in one
 * {@link AtomicReference}. Fencing publishes a whole new incarnation in a single write. There is no
 * window in which the slot has been cleared and the ring has not, and no lock is needed to make the
 * two agree.
 *
 * <p>That shape also settles the hardest problem in the quiesce protocol without any coordination at
 * all. ADR-0002 states plainly that <b>Voidcraft never attempts to join the physics thread</b>: the
 * engine owns it and publishes no server unload event, so no ordering with its teardown can be
 * relied on. A listener that captured an incarnation before the fence keeps writing into that
 * incarnation's ring afterwards — and nothing drains it, because the game thread drains the ring of
 * whichever incarnation is current. The frames fall on the floor of an object that will be
 * collected. Epoch-based rejection is what makes a late frame harmless, and this is that rejection
 * expressed as ownership rather than as a comparison somebody has to remember to write.
 */
@CalledOn({ThreadRole.GAME, ThreadRole.PHYSICS})
public final class ShipPhysicsBridge {

    /**
     * One incarnation's cross-thread state, published and replaced as a unit.
     *
     * @param ship            the handle this incarnation serves; a frame naming any other is not its
     *                        business
     * @param mailbox         the game-to-physics command slot
     * @param results         the physics-to-game result ring
     * @param fenceGeneration how many fences preceded this incarnation, so a holder of a stale
     *                        incarnation is identifiable without comparing object identity
     * @param physTickIndex   how many results the backend has produced <b>for this incarnation</b>.
     *                        It lives here for the same reason the mailbox and the ring do: a
     *                        counter reset beside the fence leaves a window in which a physics
     *                        thread that passed the generation check, then stalled, increments after
     *                        the reset ΓÇö so a new incarnation inherits a count of one and the
     *                        "never reported on" guard passes a frame early. A component of the
     *                        incarnation starts at zero by construction, with no reset and no
     *                        window. ADR-0002's rule R4 asks for exactly this: the watermark clears
     *                        on every departure from ACTIVE.
     */
    public record Incarnation(
            ShipHandle ship,
            ActuatorMailbox mailbox,
            PhysicsResultRing results,
            long fenceGeneration,
            AtomicLong physTickIndex) {

        public Incarnation {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(mailbox, "mailbox");
            Objects.requireNonNull(results, "results");
            Objects.requireNonNull(physTickIndex, "physTickIndex");
        }

        Incarnation(ShipHandle ship, int ringCapacity, long fenceGeneration) {
            this(ship, new ActuatorMailbox(), new PhysicsResultRing(ringCapacity), fenceGeneration,
                    new AtomicLong());
        }
    }

    private final AtomicReference<Incarnation> current;
    private final AtomicLong fenceGeneration = new AtomicLong(1L);
    private final AtomicLong backendGeneration = new AtomicLong(1L);
    private final AtomicLong lastResultNanos;
    private final AtomicLong supersededPublishes = new AtomicLong();
    private final int ringCapacity;

    public ShipPhysicsBridge(ShipHandle ship, int ringCapacity) {
        this(ship, ringCapacity, System.nanoTime());
    }

    /**
     * @param createdAtNanos the reading of the same clock the physics side will stamp results with.
     *                       Silence is measured from here rather than from the first result, so a
     *                       listener that never attached at all is visible to the watchdog instead
     *                       of looking like a bridge that is merely young.
     */
    public ShipPhysicsBridge(ShipHandle ship, int ringCapacity, long createdAtNanos) {
        Objects.requireNonNull(ship, "ship");
        this.ringCapacity = ringCapacity;
        this.current = new AtomicReference<>(
                new Incarnation(ship, ringCapacity, fenceGeneration.get()));
        this.lastResultNanos = new AtomicLong(createdAtNanos);
    }

    /**
     * The incarnation to work against.
     *
     * <p>The physics side reads this <b>once</b> and keeps it for the duration of its work. Re-reading
     * mid-tick would mean a listener that straddles a fence writes half its results into each
     * incarnation, which is exactly the ambiguity the fence exists to remove.
     */
    @CalledOn({ThreadRole.GAME, ThreadRole.PHYSICS})
    public Incarnation incarnation() {
        return current.get();
    }

    public ShipHandle ship() {
        return current.get().ship();
    }

    /**
     * Publishes an actuator frame for the current incarnation.
     *
     * <p>Three outcomes, and the split between them is the point:
     *
     * <ul>
     *   <li>the frame names the current incarnation — it is written to the slot;
     *   <li>the frame names an <b>older</b> incarnation — it is dropped and counted. A lifecycle
     *       transition may land in phase P8, after a solver captured a handle in P5, so a P10
     *       publisher holding a superseded handle is routine rather than defective. The frame is
     *       destined for a ship incarnation that no longer exists; dropping it is what the fence is
     *       for, and {@link #supersededPublishCount()} is what stops the drop being silent;
     *   <li>the frame names a <b>newer</b> incarnation — {@link ShipApiContractViolation}. The caller
     *       has observed a transition this bridge was never told about, so the fence was not run.
     *       That is a defect in the wiring rather than a race, and ADR-0006 D9 throws for defects.
     * </ul>
     */
    @CalledOn(ThreadRole.GAME)
    public void publish(ActuatorFrame frame) {
        Objects.requireNonNull(frame, "frame");
        Incarnation incarnation = current.get();
        ShipHandle target = frame.ship();
        if (!target.ship().equals(incarnation.ship().ship())) {
            throw new ShipApiContractViolation("actuator frame for " + target
                    + " was published to the bridge of " + incarnation.ship());
        }
        if (target.equals(incarnation.ship())) {
            incarnation.mailbox().publish(frame);
            return;
        }
        if (target.supersedes(incarnation.ship())) {
            throw new ShipApiContractViolation("actuator frame for " + target
                    + " is newer than the bridge's own " + incarnation.ship()
                    + "; the lifecycle fence for that transition was never run");
        }
        supersededPublishes.incrementAndGet();
    }

    /**
     * Accepts a result produced by the physics side against the incarnation it was handed.
     *
     * <p>The frame is offered to that incarnation's ring whether or not the incarnation is still
     * current. A fenced ring has no reader, so the offer is harmless; deciding here would need a
     * comparison that could go stale between the test and the offer anyway.
     *
     * @param observedAtNanos the physics side's reading of the same clock the watchdog is asked
     *                        about, so that staleness is measured rather than assumed
     */
    @CalledOn(ThreadRole.PHYSICS)
    public void acceptResult(Incarnation incarnation, PhysicsResultFrame frame, long observedAtNanos) {
        Objects.requireNonNull(incarnation, "incarnation");
        Objects.requireNonNull(frame, "frame");
        incarnation.results().offer(frame);
        if (incarnation.fenceGeneration() == current.get().fenceGeneration()) {
            lastResultNanos.set(observedAtNanos);
        }
    }

    /**
     * Drains the current incarnation's results, in phase P1.
     *
     * <p>A handle that is not the current incarnation's drains nothing. The caller is looking at a
     * ship that has been superseded, and ADR-0002 requires a rejected frame never to touch domain
     * state.
     */
    @CalledOn(ThreadRole.GAME)
    public PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(consumer, "consumer");
        Incarnation incarnation = current.get();
        if (!ship.equals(incarnation.ship())) {
            return PhysicsDrainSummary.EMPTY;
        }
        return incarnation.results().drain(consumer);
    }

    /** Runs the lifecycle fence, stamping the watchdog with the current clock. */
    @CalledOn(ThreadRole.GAME)
    public void fence(ShipHandle nextIncarnation) {
        fence(nextIncarnation, System.nanoTime());
    }

    /**
     * Runs the lifecycle fence: one atomic write that replaces the command slot and the result ring
     * together.
     *
     * <p>The watchdog restarts here. A ship that has just been fenced has had no chance to produce a
     * result, and reporting it as stalled would make every reload look like a dead physics backend.
     *
     * @throws ShipApiContractViolation if the next incarnation does not supersede the current one.
     *         ADR-0006 D1 has the epoch count transitions and never go backwards; a fence that did
     *         not advance it would make a stale handle indistinguishable from a live one.
     */
    @CalledOn(ThreadRole.GAME)
    public void fence(ShipHandle nextIncarnation, long atNanos) {
        Objects.requireNonNull(nextIncarnation, "nextIncarnation");
        Incarnation incarnation = current.get();
        if (!nextIncarnation.supersedes(incarnation.ship())) {
            throw new ShipApiContractViolation("a lifecycle fence must advance the epoch of the ship it"
                    + " fences: " + incarnation.ship() + " -> " + nextIncarnation);
        }
        current.set(new Incarnation(nextIncarnation, ringCapacity, fenceGeneration.incrementAndGet()));
        lastResultNanos.set(atNanos);
    }

    /**
     * The backend generation, advanced whenever a physics listener attaches.
     *
     * <p>ADR-0002 requires "a backend generation plus a staleness watchdog so a stalled or restarted
     * listener is detectable rather than silent". The two answer different questions: the generation
     * says the listener was replaced, the watchdog says it went quiet. A restarted backend that
     * resumes at full rate is invisible to the watchdog and visible here.
     */
    public long backendGeneration() {
        return backendGeneration.get();
    }

    public void onBackendAttached() {
        backendGeneration.incrementAndGet();
    }

    public long supersededPublishCount() {
        return supersededPublishes.get();
    }

    public long nanosSinceLastResult(long nowNanos) {
        return nowNanos - lastResultNanos.get();
    }

    public boolean physicsStalled(long nowNanos, long thresholdNanos) {
        return nanosSinceLastResult(nowNanos) > thresholdNanos;
    }
}
