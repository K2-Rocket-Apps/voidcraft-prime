package dev.voidcraft.bootstrap.shield;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The server tick plays every running show; one that throws must not take the tick, the other shows or the server
 * down with it.
 */
class ShieldShowRunnerTickTest {

    @Test
    @DisplayName("a show that throws is dropped and handed over once; the shows either side of it play on")
    void oneThrowingShowIsDroppedAndTheOthersPlay() {
        Map<String, String> shows = new LinkedHashMap<>();
        shows.put("a", "a");
        shows.put("b", "b");
        shows.put("c", "c");
        List<String> played = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        RuntimeException boom = new IllegalStateException("boom");
        List<RuntimeException> caught = new ArrayList<>();

        for (int tick = 0; tick < 3; tick++) {
            assertDoesNotThrow(() -> ShieldShowRunner.each(shows.values().iterator(), show -> {
                if (show.equals("b")) {
                    throw boom;
                }
                played.add(show);
                return true;
            }, (show, failure) -> {
                failed.add(show);
                caught.add(failure);
            }));
        }

        assertEquals(List.of("a", "c", "a", "c", "a", "c"), played);
        assertEquals(List.of("b"), failed, "handed over once, then gone");
        assertSame(boom, caught.get(0));
        assertEquals(List.of("a", "c"), List.copyOf(shows.keySet()));
    }

    @Test
    @DisplayName("a show that is over is removed, and is not handed over as a failure")
    void aFinishedShowIsRemoved() {
        Map<String, String> shows = new LinkedHashMap<>();
        shows.put("a", "a");
        shows.put("b", "b");
        List<String> failed = new ArrayList<>();

        ShieldShowRunner.each(shows.values().iterator(), show -> !show.equals("a"),
                (show, failure) -> failed.add(show));

        assertEquals(List.of("b"), List.copyOf(shows.keySet()));
        assertEquals(List.of(), failed);
    }

    @Test
    @DisplayName("a failure while handling a failure does not escape the tick either")
    void aThrowingHandlerIsContained() {
        Map<String, String> shows = new LinkedHashMap<>();
        shows.put("a", "a");
        shows.put("b", "b");
        List<String> played = new ArrayList<>();

        assertDoesNotThrow(() -> ShieldShowRunner.each(shows.values().iterator(), show -> {
            if (show.equals("a")) {
                throw new IllegalStateException("boom");
            }
            played.add(show);
            return true;
        }, (show, failure) -> {
            throw new IllegalStateException("and again");
        }));

        assertEquals(List.of("b"), played);
        assertEquals(List.of("b"), List.copyOf(shows.keySet()));
    }
}
