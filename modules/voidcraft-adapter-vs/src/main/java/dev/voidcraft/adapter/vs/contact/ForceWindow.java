package dev.voidcraft.adapter.vs.contact;

import java.util.Collection;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import org.joml.Vector3dc;

/**
 * Single physics-thread rendezvous for one isolated contact in one VS dispatch.
 * Capture just before each original queue drains. Only the last return can
 * start a solve. The owner must cancel an unfinished window at the dispatch
 * boundary and revalidate its bindings and step before authorizing a response.
 */
public final class ForceWindow {
    public interface Body {
        Slot contactSlot();
        boolean queueEmpty();
        void drainReaction();
    }

    public static final class Slot {
        private ForceWindow window;
        private HostLoads loads;
        private boolean complete;

        public boolean armed() {
            return window != null;
        }

        public void capture(Collection<? extends Vector3dc> force, Collection<? extends Vector3dc> torque,
                Collection<? extends Vector3dc> localForce, Collection<? extends Vector3dc> localTorque,
                Collection<? extends Vector3dc> pointForce, Collection<? extends Vector3dc> arm) {
            if (window == null) return;
            if (loads != null) {
                window.cancel();
                return;
            }
            try {
                loads = HostLoads.queued(force, torque, localForce, localTorque, pointForce, arm);
            } catch (IllegalArgumentException unsupported) {
                window.cancel();
            }
        }

        public void drained() {
            if (window == null) return;
            if (loads == null || complete) {
                window.cancel();
                return;
            }
            complete = true;
            window.ready();
        }

        private void clear() {
            window = null;
            loads = null;
            complete = false;
        }
    }

    private final Body first, second;
    private final Slot left, right;
    private final BooleanSupplier valid;
    private final BiPredicate<HostLoads, HostLoads> submit;
    private final Runnable rejected;
    private final Runnable complete;
    private boolean finished;

    private ForceWindow(Body a, Body b, BooleanSupplier valid,
            BiPredicate<HostLoads, HostLoads> submit, Runnable rejected, Runnable complete) {
        first = a;
        second = b;
        left = Objects.requireNonNull(a.contactSlot());
        right = b == null ? null : Objects.requireNonNull(b.contactSlot());
        this.valid = Objects.requireNonNull(valid);
        this.submit = Objects.requireNonNull(submit);
        this.rejected = Objects.requireNonNull(rejected);
        this.complete = Objects.requireNonNull(complete);
    }

    /** Null second body means static terrain. A busy slot refuses the whole pair. */
    public static ForceWindow arm(Body a, Body b, BooleanSupplier valid,
            BiPredicate<HostLoads, HostLoads> submit, Runnable rejected) {
        return arm(a, b, valid, submit, rejected, () -> {});
    }

    /** Complete once after both host reactions drain, never on cancellation or refusal. */
    public static ForceWindow arm(Body a, Body b, BooleanSupplier valid,
            BiPredicate<HostLoads, HostLoads> submit, Runnable rejected, Runnable complete) {
        var pair = new ForceWindow(a, b, valid, submit, rejected, complete);
        if (pair.left == pair.right || pair.left.armed() || pair.right != null && pair.right.armed()) return null;
        pair.left.window = pair;
        if (pair.right != null) pair.right.window = pair;
        return pair;
    }

    private void detach() {
        finished = true;
        left.clear();
        if (right != null) right.clear();
    }

    public void cancel() {
        if (finished) return;
        detach();
        rejected.run();
    }

    private void ready() {
        if (!left.complete || right != null && !right.complete) return;
        var a = left.loads;
        var b = right == null ? null : right.loads;
        // The extra flush invokes the same callbacks. Disarm both slots
        // before any user code, including a refusal or an exception.
        detach();
        boolean accepted;
        try {
            accepted = first.queueEmpty() && (second == null || second.queueEmpty())
                    && valid.getAsBoolean() && submit.test(a, b);
            if (accepted) {
                first.drainReaction();
                if (second != null) second.drainReaction();
            }
        } catch (RuntimeException | Error failure) {
            // A partial host drain must never be retried as a new impulse.
            // Tell the owner to retain its receipts, then propagate the
            // original host error even if the rejection handler also fails.
            try {
                rejected.run();
            } catch (RuntimeException | Error secondary) {
                if (secondary != failure) failure.addSuppressed(secondary);
            }
            throw failure;
        }
        if (!accepted) {
            rejected.run();
            return;
        }
        complete.run();
    }
}
