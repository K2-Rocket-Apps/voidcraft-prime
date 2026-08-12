package dev.voidcraft.domain.bridge;

import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.FIRST;
import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.actuator;
import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.nextIncarnationOf;
import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.result;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The part ADR-0002 Decision D3 explicitly says its own harness could not prove.
 *
 * <p>That record's scenarios are single threaded on purpose — they establish ordering, staleness,
 * and ownership, and it says outright that they "cannot prove the Java memory model". It assigns
 * concurrency tests for the bridge to this issue. These run two real threads against the real
 * primitives and assert the properties a lock-free structure can actually get wrong: conservation,
 * ordering, and that nothing published before a fence survives it.
 *
 * <p>A stress test cannot prove the absence of a race, and this one does not claim to. What it can
 * do is fail on the races these structures would plausibly have — a lost frame, a double delivery,
 * a drop that was never counted — under real contention rather than under an interleaving a
 * single-threaded harness chose.
 */
class PhysicsBridgeConcurrencyTest {

    private static final int FRAMES = 100_000;
    private static final int CAPACITY = 64;

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    @DisplayName("every offered frame is either delivered exactly once or counted as dropped exactly once")
    void offeredFramesAreConserved() throws InterruptedException {
        PhysicsResultRing ring = new PhysicsResultRing(CAPACITY);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(2);

        List<Long> delivered = new ArrayList<>(FRAMES);
        long[] dropped = {0L};

        Thread producer = new Thread(() -> {
            started.countDown();
            await(started);
            for (long index = 0; index < FRAMES; index++) {
                ring.offer(result(FIRST, index + 1, index));
            }
        }, "phys-producer");

        Thread consumer = new Thread(() -> {
            started.countDown();
            await(started);
            // The consumer keeps draining until the producer has finished *and* a drain comes back
            // empty. Draining a fixed number of times would leave frames behind and turn a
            // conservation failure into a passing test. The liveness check is read *before* the
            // drain: a producer that finished after the drain started may still have offered a
            // frame this drain did not see.
            while (true) {
                boolean producerFinished = !producer.isAlive();
                PhysicsDrainSummary summary = ring.drain(frame -> delivered.add(frame.physTickIndex()));
                dropped[0] += summary.droppedBySupersession();
                if (producerFinished && summary.delivered() == 0) {
                    return;
                }
            }
        }, "game-consumer");

        runBoth(producer, consumer, failure);

        assertNull(failure.get(), "no thread may fail");
        assertEquals(FRAMES, delivered.size() + dropped[0],
                "a frame that was neither delivered nor counted as dropped has been lost");
        assertStrictlyIncreasing(delivered);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    @DisplayName("a reader always sees the newest published frame, and never an older one")
    void mailboxPublishesMonotonicallyAndVisibly() throws InterruptedException {
        ActuatorMailbox mailbox = new ActuatorMailbox();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(2);
        long[] observed = {0L};

        // Published before either thread starts, so the reader's first look always finds a frame.
        //
        // The liveness assertion below used to depend on the reader being scheduled at least once
        // inside the producer's run; two reviewers measured that failing 26/300 and 5/200 in a warm
        // JVM, where 100,000 publishes take about 2.5 ms. The test is also renamed: it was called
        // "never publishes a torn frame", which it cannot check — ActuatorFrame is a record of
        // records, so JMM final-field semantics make tearing unreachable whatever the mailbox does,
        // and a plain non-volatile field would have passed. What it really proves is visibility and
        // monotonicity, which is what the name now says.
        mailbox.publish(actuator(FIRST, 1L));

        Thread producer = new Thread(() -> {
            started.countDown();
            await(started);
            for (long version = 2; version <= FRAMES; version++) {
                mailbox.publish(actuator(FIRST, version));
            }
        }, "game-publisher");

        Thread reader = new Thread(() -> {
            started.countDown();
            await(started);
            long highest = 0L;
            // do-while: one observation is guaranteed regardless of scheduling, because a frame was
            // published before either thread started.
            do {
                ActuatorFrame frame = mailbox.read().orElse(null);
                if (frame == null) {
                    throw new AssertionError("the mailbox was empty after a frame was published");
                }
                // If the reader ever saw a version that had gone backwards, the slot would be
                // handing out something the publisher had already replaced — the aliasing ADR-0002
                // forbids, and the failure a plain non-volatile field would actually produce.
                if (frame.frameVersion() < highest) {
                    throw new AssertionError("frame version went backwards: "
                            + frame.frameVersion() + " after " + highest);
                }
                highest = frame.frameVersion();
                observed[0]++;
            } while (producerAlive(producer));
        }, "phys-reader");

        runBoth(producer, reader, failure);

        assertNull(failure.get(), "no thread may fail");
        assertTrue(observed[0] > 0, "the reader must actually have observed frames");
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    @DisplayName("nothing produced before a fence is delivered after it")
    void theFenceHoldsUnderContention() throws InterruptedException {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(2);
        ShipHandle second = nextIncarnationOf(FIRST);

        // Captured here, on the main thread, before either thread starts.
        //
        // An earlier revision captured it inside the physics thread, after the same latch the game
        // thread used to reach `fence`. Nothing ordered the two, so the test asserted its property
        // only when the physics thread happened to win — and two reviewers measured independently
        // that it stops winning once `fence` is JIT-compiled: 9/12 and 18/40 failures warm against
        // 0/12 cold. It passed on this machine for the same reason it would have failed on a faster
        // one. Thread.start() gives the happens-before edge, the fence still races the offers, and
        // the property under test is now the one the name claims.
        ShipPhysicsBridge.Incarnation held = bridge.incarnation();

        Thread physics = new Thread(() -> {
            started.countDown();
            await(started);
            for (long index = 0; index < FRAMES; index++) {
                // Deliberately keeps the incarnation captured before the fence, exactly as a
                // Valkyrien Skies listener that has not noticed the ship left the loaded set would.
                bridge.acceptResult(held, result(FIRST, index + 1, index), index);
            }
        }, "phys-producer");

        List<PhysicsResultFrame> afterFence = new ArrayList<>();
        Thread game = new Thread(() -> {
            started.countDown();
            await(started);
            bridge.fence(second);
            while (producerAlive(physics)) {
                bridge.drainResults(second, afterFence::add);
            }
            bridge.drainResults(second, afterFence::add);
        }, "game-thread");

        runBoth(physics, game, failure);

        assertNull(failure.get(), "no thread may fail");
        assertEquals(List.of(), afterFence,
                "a frame from the incarnation the fence ended must never reach domain state");
    }

    private static void runBoth(Thread first, Thread second, AtomicReference<Throwable> failure)
            throws InterruptedException {
        Thread.UncaughtExceptionHandler handler = (thread, thrown) -> failure.compareAndSet(null, thrown);
        first.setUncaughtExceptionHandler(handler);
        second.setUncaughtExceptionHandler(handler);
        // Daemon, so that a genuinely wedged thread fails the build instead of hanging it: these
        // loops are unbounded by design, and a non-daemon survivor keeps the Gradle test JVM alive
        // forever after the results have already been reported.
        first.setDaemon(true);
        second.setDaemon(true);
        first.start();
        second.start();
        // Two joins of 20s each fit inside the 60s @Timeout, so a hang surfaces as this assertion
        // rather than as JUnit interrupting the first join and never reaching the second.
        first.join(TimeUnit.SECONDS.toMillis(20));
        second.join(TimeUnit.SECONDS.toMillis(20));
        assertTrue(!first.isAlive() && !second.isAlive(), "both threads must finish");
    }

    private static boolean producerAlive(Thread producer) {
        return producer.isAlive();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static void assertStrictlyIncreasing(List<Long> delivered) {
        for (int index = 1; index < delivered.size(); index++) {
            assertTrue(delivered.get(index) > delivered.get(index - 1),
                    "frames must arrive in production order; " + delivered.get(index)
                            + " followed " + delivered.get(index - 1));
        }
    }
}
