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
     * @param capacity slots in the ring; a positive power of two, so the position wraps by masking
     *                 rather than by a modulo that would break when the position counter overflows
     */
    public PhysicsResultRing(int capacity) {
        if (capacity <= 0 || Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException(
                    "result ring capacity must be a positive power of two, got " + capacity);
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
     * Publishes a result, dropping the oldest queued frame if the ring is full.
     *
     * <p>Never blocks and never allocates. ADR-0002 forbids the physics thread from touching
     * anything that could block, and a bounded structure that blocks when full is a bounded
     * structure only on paper.
     */
    @CalledOn(ThreadRole.PHYSICS)
    public void offer(PhysicsResultFrame frame) {
        Objects.requireNonNull(frame, "frame");
        while (!enqueue(frame)) {
            if (poll() != null) {
                dropped.incrementAndGet();
            }
            // A null poll means the consumer emptied the ring between the failed enqueue and here,
            // so a slot is free and the retry will take it. Nothing was dropped, so nothing counts.
        }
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
