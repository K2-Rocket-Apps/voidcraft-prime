package dev.voidcraft.domain.bridge;

import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The game-thread-to-physics-thread half of ADR-0002 Decision D3's bridge: one slot per ship
 * incarnation, in which an unread frame is <i>replaced</i> rather than queued.
 *
 * <p>Replacement rather than queueing is the whole design. ADR-0006 D7 established that the physics
 * thread runs faster than the server tick — ADR-0005 observed 60 Hz against 20 Hz — so the same
 * frame is read several times before the game thread writes another. A queue would hand the backend
 * a backlog of forces the game thread had already superseded, and would need a capacity nobody can
 * choose honestly. A slot cannot fall behind.
 *
 * <p><b>Publication.</b> ADR-0002 D3 requires the slot to be published through an
 * {@link AtomicReference} rather than a plain field read by two threads, and that is what this is.
 * The frame itself is an immutable record of immutable records, so the release/acquire edge the
 * atomic reference provides is enough: the physics thread that reads the reference sees a whole
 * frame or the previous one, never a partially initialised object.
 *
 * <p><b>Finiteness is not checked here, deliberately.</b> ADR-0002 D3 requires outbound forces to be
 * validated for finiteness so the game thread never hands a backend a value it cannot integrate.
 * ADR-0006 D2 met that requirement structurally instead: {@code ModelVector} refuses a non-finite
 * component in its constructor, so a {@code Wrench} carrying NaN cannot be built and an
 * {@link ActuatorFrame} carrying one cannot exist. A second check here could never fire. This
 * repository's standard is that a rule with no reachable failure is dead code wearing a rule's
 * clothes, so the guarantee is asserted where it actually lives.
 */
@CalledOn({ThreadRole.GAME, ThreadRole.PHYSICS})
public final class ActuatorMailbox {

    private final AtomicReference<ActuatorFrame> slot = new AtomicReference<>();

    /**
     * Writes the newest frame, replacing whatever the physics thread has not read.
     *
     * <p>Called only from the game thread, in phase P10. Because there is exactly one writer, the
     * read-then-set below cannot lose an update: no other thread ever writes this slot.
     *
     * @throws ShipApiContractViolation if the frame version does not advance. ADR-0002 D3 is
     *         explicit that this is a defect in the game thread rather than backpressure, and
     *         ADR-0006 D9 throws for defects rather than returning a fault a caller might handle.
     */
    @CalledOn(ThreadRole.GAME)
    public void publish(ActuatorFrame frame) {
        Objects.requireNonNull(frame, "frame");
        ActuatorFrame previous = slot.get();
        if (previous != null && frame.frameVersion() <= previous.frameVersion()) {
            throw new ShipApiContractViolation("actuator frame version " + frame.frameVersion()
                    + " does not advance past " + previous.frameVersion() + " for " + frame.ship());
        }
        slot.set(frame);
    }

    /**
     * Reads the newest frame without consuming it.
     *
     * <p>Not consuming is the correct reading of a continuous force held for a tick: the backend
     * applies it on every physics step until the game thread replaces it. A consuming read would
     * apply a thruster on one substep in three.
     */
    @CalledOn(ThreadRole.PHYSICS)
    public Optional<ActuatorFrame> read() {
        return Optional.ofNullable(slot.get());
    }

    /**
     * Empties the slot as part of the lifecycle fence.
     *
     * <p>Clearing also restarts the version watermark, for the same reason ADR-0002 clears R4's on
     * every departure from {@code ACTIVE}: a new incarnation starts its own version sequence, and a
     * retained watermark would refuse every frame of it forever.
     */
    @CalledOn(ThreadRole.GAME)
    public void clear() {
        slot.set(null);
    }
}
