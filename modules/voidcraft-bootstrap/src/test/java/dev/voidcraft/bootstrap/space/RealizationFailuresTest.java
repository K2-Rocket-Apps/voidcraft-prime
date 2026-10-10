package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RealizationFailuresTest {

    private static final class Recorder implements RealizationFailures.Sink {

        final List<String> said = new ArrayList<>();

        @Override
        public void failed(RuntimeException failure) {
            said.add("failed: " + failure.getMessage());
        }

        @Override
        public void recovered() {
            said.add("recovered");
        }
    }

    @Test
    @DisplayName("a pass that keeps failing for fifty passes is reported once and its recovery once, though four of "
            + "every five ticks do not throw (review m1)")
    void onceThenRecovered() {
        Recorder recorder = new Recorder();
        RealizationFailures failures = new RealizationFailures(recorder);
        failures.afterTick(null, false);
        for (int pass = 0; pass < 50; pass++) {
            failures.afterTick(new IllegalStateException("index down"), true);
            for (int between = 0; between < 4; between++) {
                failures.afterTick(null, true);
            }
        }
        assertEquals(List.of("failed: index down"), recorder.said);
        failures.afterTick(null, false);
        failures.afterTick(null, false);
        assertEquals(List.of("failed: index down", "recovered"), recorder.said);
    }

    @Test
    @DisplayName("a ticket renewal that throws every twentieth tick, with the ticks between not throwing but the "
            + "renewal still failing, is reported once and recovered once (review m-g)")
    void aRenewalThatRecursOnSomeTicks() {
        Recorder recorder = new Recorder();
        RealizationFailures failures = new RealizationFailures(recorder);
        for (int renewal = 0; renewal < 30; renewal++) {
            failures.afterTick(new IllegalStateException("keep chunk"), true);
            for (int between = 0; between < 19; between++) {
                failures.afterTick(null, true);
            }
        }
        assertEquals(List.of("failed: keep chunk"), recorder.said);
        failures.afterTick(null, false);
        assertEquals(List.of("failed: keep chunk", "recovered"), recorder.said);
    }

    @Test
    @DisplayName("a failure that nothing says is still failing recovers at the next tick that works, and a new "
            + "failure after that is reported again")
    void aFailureOutsideAPass() {
        Recorder recorder = new Recorder();
        RealizationFailures failures = new RealizationFailures(recorder);
        failures.afterTick(new IllegalStateException("placer"), false);
        failures.afterTick(null, false);
        failures.afterTick(new IllegalStateException("placer again"), false);
        assertEquals(List.of("failed: placer", "recovered", "failed: placer again"), recorder.said);
    }
}
