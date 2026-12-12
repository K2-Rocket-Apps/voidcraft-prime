package dev.voidcraft.model.collision;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Issue #646 section 9: the kernel's worst-case cost and what it allocates. The worst case is two free bodies with
 * full (non-diagonal) tensors, slip, a measurement and a measured impulse: every branch of the arithmetic runs.
 *
 * <p>It asserts only loose bounds (a shared CI runner's timing is not a benchmark) and prints the measured numbers;
 * the PR records them with the machine they came from.
 */
class ContactMathBenchmarkTest {

    private static final int INPUTS = 1024;
    private static final int WARMUP = 200_000;
    private static final int MEASURED = 1_000_000;

    @Test
    void oneSolveIsBoundedInTimeAndAllocatesOnlyItsOutput() {
        Random random = new Random(7);
        ContactInput[] inputs = new ContactInput[INPUTS];
        for (int i = 0; i < INPUTS; i++) {
            ContactInput input = ContactMathRotationTest.randomPair(random, random.nextDouble());
            var a = (ContactBody.Free) input.bodyA();
            var b = (ContactBody.Free) input.bodyB();
            inputs[i] = input.withObservation(new ContactObservation(a, b, 1000)).withMeasuredNormalImpulse(1.0e6);
        }
        long sink = 0;
        for (int i = 0; i < WARMUP; i++) {
            sink += consume(ContactMath.solve(inputs[i & (INPUTS - 1)]));
        }
        long allocatedBefore = allocatedBytes();
        long start = System.nanoTime();
        for (int i = 0; i < MEASURED; i++) {
            sink += consume(ContactMath.solve(inputs[i & (INPUTS - 1)]));
        }
        long elapsed = System.nanoTime() - start;
        long allocated = allocatedBytes() - allocatedBefore;
        double nanos = (double) elapsed / MEASURED;
        double bytes = allocatedBefore < 0 ? -1 : (double) allocated / MEASURED;
        System.out.printf("ContactMath worst case: %.1f ns/solve, %.0f bytes/solve allocated (%d solves; sink %d)%n",
                nanos, bytes, MEASURED, sink);
        assertTrue(nanos < 20_000, "a solve took " + nanos + " ns on average");
        if (allocatedBefore >= 0) {
            // The immutable trace: about two dozen small records, vectors and optionals. No arrays, no collections.
            assertTrue(bytes < 3_000, "a solve allocated " + bytes + " bytes on average");
        }
    }

    private static long consume(ContactSolution solution) {
        return solution instanceof ContactSolution.Solved solved
                ? solved.trace().ledger().authorizedJoules().value() & 1 : 2;
    }

    /**
     * This thread's allocated bytes, read reflectively: the counter is on {@code com.sun.management.ThreadMXBean} and
     * ADR-0002's boundary rules approve no {@code com.sun} reference, so it is found reflectively, as
     * {@code CompartmentBenchmarkTest} does.
     * Answers -1 when the JDK does not expose it.
     */
    private static long allocatedBytes() {
        try {
            java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
            // The implementation class is not accessible; the exported interface it implements is. Look the method up
            // on the bean's public interfaces rather than naming any of them.
            for (Class<?> type : threads.getClass().getInterfaces()) {
                try {
                    Method method = type.getMethod("getThreadAllocatedBytes", long.class);
                    return (long) method.invoke(threads, Thread.currentThread().getId());
                } catch (NoSuchMethodException absent) {
                    // not this interface
                }
            }
            return -1;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return -1;
        }
    }
}
