package dev.voidcraft.domain.bridge;

import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * The physics-thread-to-game-thread half of ADR-0002 Decision D3's bridge: bounded, lock-free, and
 * honest about what it threw away.
 *
 * <p>ADR-0002 requires "a proven bounded single-producer/single-consumer structure with per-slot
 * sequence publication, not an {@code ArrayDeque}", and it requires the ring to drop the
 * <b>oldest</b> superseded frame and count it. Those two requirements pull against each other: a
 * textbook single-producer ring cannot drop its own oldest element, because the head belongs to the
 * consumer and stealing it would race with a consumer that is reading exactly there.
 *
 * <p>This is Dmitry Vyukov's bounded queue, in which every slot carries its own sequence counter and
 * both ends advance by compare-and-set. That is what makes the resolution safe: when the producer
 * finds the ring full it performs a <b>real dequeue</b> and counts it as a drop, and that dequeue
 * competes with the consumer's through the same compare-and-set on the same position. Whichever
 * thread wins the position owns that frame exclusively; the loser retries. So a frame is delivered
 * exactly once or dropped exactly once, never both and never neither — which is the property the
 * concurrency test asserts by conservation over a hundred thousand frames.
 *
 * <p><b>Two stated conditions on that guarantee</b>, because an unqualified one would be false:
 *
 * <ul>
 *   <li>the capacity is at least two. At one, Vyukov's encoding cannot distinguish a filled slot
 *       from a free one and the ring overwrites silently; the constructor refuses it;
 *   <li>the consumer does not throw. A {@link PhysicsResultConsumer} that propagates out of
 *       {@link #drain} leaves a frame already claimed from the ring and neither delivered nor
 *       counted. ADR-0002 makes phase P1 the tick's own code, so a throwing consumer is a defect in
 *       the tick driver rather than a case to recover from — but the guarantee is conditional on it
 *       and says so rather than implying otherwise.
 * </ul>
 *
 * <p>The sequence counters are the publication edge. A producer writes the value and <i>then</i>
 * releases the slot by advancing its sequence; a consumer acquires the sequence before reading the
 * value. A consumer therefore cannot observe a slot the producer has not finished writing, which is
 * the guarantee a plain array and a volatile index do not give.
 *
 * <p><b>A drain is bounded by capacity.</b> Draining until empty would let a physics thread running
 * at three times the tick rate hold the game thread in phase P1 indefinitely. One drain therefore
 * takes at most one ring's worth, which is also all a tick can have needed: ADR-0002 has P1 keep the
 * newest survivor, and anything beyond a ring's worth was superseded before the tick began.
 */
@CalledOn({ThreadRole.GAME, ThreadRole.PHYSICS})
public final class PhysicsResultRing {

    private final AtomicReferenceArray<PhysicsResultFrame> values;
    private final AtomicLong[] sequences;
    private final int capacity;
    private final int mask;

    private final AtomicLong enqueuePosition = new AtomicLong();
    private final AtomicLong dequeuePosition = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();

    /**
     * @param capacity slots in the ring; a power of two of <b>at least two</b>, so the position
     *                 wraps by masking rather than by a modulo that would break when the position
     *                 counter overflows
     * @throws IllegalArgumentException for a capacity of one, which this algorithm cannot express.
     *         Vyukov's encoding distinguishes "filled at position p" ({@code seq == p + 1}) from
     *         "free for position p" ({@code seq == p + capacity}); at capacity one those are the
     *         same value, so the ring never reports itself full. It overwrites in place — losing a
     *         frame without delivering it and without counting it as dropped, which is precisely the
     *         conservation property this class exists to provide — and then leaves the enqueue
     *         position a lap ahead of a dequeue position that can never catch up, so {@link #drain}
     *         spins forever on the <b>game thread</b>. Three independent reviewers found this; one
     *         executed it. Vyukov's original asserts the same bound for the same reason.
     */
    public PhysicsResultRing(int capacity) {
        if (capacity < 2 || Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException(
                    "result ring capacity must be a power of two of at least two, got " + capacity);
        }
        this.capacity = capacity;
        this.mask = capacity - 1;
        this.values = new AtomicReferenceArray<>(capacity);
        this.sequences = new AtomicLong[capacity];
        for (int slot = 0; slot < capacity; slot++) {
            this.sequences[slot] = new AtomicLong(slot);
        }
    }

    public int capacity() {
        return capacity;
    }

    /**
     * Publishes a result, dropping the oldest queued frame if the ring is full — and dropping the
     * <b>new</b> one rather than waiting, in the one case where the oldest cannot be taken.
     *
     * <p>Never blocks, never allocates, and <b>terminates in a bounded number of steps</b>. The last
     * of those was not true of an earlier revision and the difference matters, because this runs on
     * the thread ADR-0002 says must never block.
     *
     * <p>The case is narrow and real. When the ring is full the enqueue slot <i>is</i> the dequeue
     * slot. A consumer that has won the dequeue compare-and-set but not yet executed its sequence
     * release — three instructions later — leaves that slot satisfying neither the enqueue condition
     * nor a further dequeue's. The producer's loop then alternates failed-enqueue and empty-poll
     * with nothing to do but retry, so an earlier revision spun until the consumer was rescheduled:
     * the physics thread's forward progress coupled to the game thread holding a core, and one
     * scheduler quantum of preemption costing a full spin. On the way in it also drained and counted
     * the entire rest of the ring, so a moment's preemption reported downstream as a starving
     * bridge.
     *
     * <p>Bounding the loop trades that for a documented inversion: in that window the newest frame
     * is discarded instead of the oldest. It is still counted, the physics thread still never waits
     * on the game thread, and the frame lost is the one whose absence matters least — the next
     * physics tick produces another.
     */
    @CalledOn(ThreadRole.PHYSICS)
    public void offer(PhysicsResultFrame frame) {
        Objects.requireNonNull(frame, "frame");
        // capacity + 1 attempts: enough to walk a full ring's worth of drops and try once more,
        // which covers every case except a consumer stalled inside its own handoff window.
        for (int attempt = 0; attempt <= capacity; attempt++) {
            if (enqueue(frame)) {
                return;
            }
            if (poll() != null) {
                dropped.incrementAndGet();
            }
            // A null poll means either the consumer emptied the ring between the failed enqueue and
            // here — so a slot is free and the retry takes it — or it is mid-handoff and no slot can
            // be taken by anyone. Nothing was removed, so nothing is counted either way.
            Thread.onSpinWait();
        }
        // The consumer is inside its handoff window. The physics thread does not wait for it.
        dropped.incrementAndGet();
    }

    /**
     * Delivers what the physics thread has produced, up to one ring's worth.
     *
     * @return what was delivered and what the ring discarded since the previous drain, so that
     *         ADR-0006's requirement that "a starving bridge does not look identical to a healthy
     *         idle one" is something a caller can actually observe
     */
    @CalledOn(ThreadRole.GAME)
    public PhysicsDrainSummary drain(PhysicsResultConsumer consumer) {
        Objects.requireNonNull(consumer, "consumer");
        int delivered = 0;
        while (delivered < capacity) {
            PhysicsResultFrame frame = poll();
            if (frame == null) {
                break;
            }
            consumer.accept(frame);
            delivered++;
        }
        long discarded = dropped.getAndSet(0L);
        return new PhysicsDrainSummary(delivered, (int) Math.min(discarded, Integer.MAX_VALUE));
    }

    /**
     * Discards everything queued without delivering it and without counting it as a drop.
     *
     * <p>Used by the lifecycle fence. Those frames belong to an incarnation that has ended, so
     * counting them would report a starving bridge where there is merely a fenced one.
     */
    @CalledOn(ThreadRole.GAME)
    public void clear() {
        for (int discarded = 0; discarded < capacity; discarded++) {
            if (poll() == null) {
                break;
            }
        }
        dropped.set(0L);
    }

    private boolean enqueue(PhysicsResultFrame frame) {
        while (true) {
            long position = enqueuePosition.get();
            int slot = (int) (position & mask);
            long difference = sequences[slot].get() - position;
            if (difference == 0L) {
                if (enqueuePosition.compareAndSet(position, position + 1L)) {
                    values.set(slot, frame);
                    // Release: the value is written before the sequence advertises the slot as
                    // readable, so a consumer that acquires this sequence sees the whole frame.
                    sequences[slot].set(position + 1L);
                    return true;
                }
            } else if (difference < 0L) {
                return false;
            }
            Thread.onSpinWait();
        }
    }

    private PhysicsResultFrame poll() {
        while (true) {
            long position = dequeuePosition.get();
            int slot = (int) (position & mask);
            long difference = sequences[slot].get() - (position + 1L);
            if (difference == 0L) {
                if (dequeuePosition.compareAndSet(position, position + 1L)) {
                    PhysicsResultFrame frame = values.get(slot);
                    values.set(slot, null);
                    // Release the slot for the producer one lap ahead.
                    sequences[slot].set(position + mask + 1L);
                    return frame;
                }
            } else if (difference < 0L) {
                return null;
            }
            Thread.onSpinWait();
        }
    }
}
