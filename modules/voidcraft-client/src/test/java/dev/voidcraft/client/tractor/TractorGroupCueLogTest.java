package dev.voidcraft.client.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorGroupCueLogTest {

    private static TractorGroupCue cue(TractorGroupEventKind kind, long source, long tick) {
        return new TractorGroupCue(kind, source, 99L, 1, tick, Optional.empty(), List.of(), List.of(),
                TractorMode.HOLD, 0, 0, 0, Optional.empty());
    }

    @Test
    @DisplayName("every cue reaches every listener in arrival order, stamped with the client tick it came in on")
    void listenersHearEveryCue() {
        TractorGroupCueLog log = new TractorGroupCueLog();
        List<TractorGroupCueLog.Heard> heard = new ArrayList<>();
        log.subscribe(heard::add);

        log.accept(cue(TractorGroupEventKind.BOOT_START, 1L, 500L), 40L);
        log.accept(cue(TractorGroupEventKind.LATCH, 1L, 560L), 100L);

        assertEquals(2, heard.size());
        assertEquals(TractorGroupEventKind.BOOT_START, heard.get(0).cue().kind());
        assertEquals(100L, heard.get(1).clientTick());
    }

    @Test
    @DisplayName("the log keeps the newest cues up to its capacity, and answers what a ship did lately")
    void boundedAndQueryable() {
        TractorGroupCueLog log = new TractorGroupCueLog();
        for (int index = 0; index < TractorGroupCueLog.CAPACITY + 10; index++) {
            log.accept(cue(TractorGroupEventKind.STRAIN_WARNING, index % 2, index), index);
        }
        assertEquals(TractorGroupCueLog.CAPACITY, log.recent().size());
        assertEquals(TractorGroupCueLog.CAPACITY + 9L, log.recent().get(log.recent().size() - 1).clientTick());
        assertTrue(log.lastFor(1L, TractorGroupCueLog.CAPACITY + 9L, 1L).isPresent());
        assertTrue(log.lastFor(5L, TractorGroupCueLog.CAPACITY + 9L, 1_000L).isEmpty());
        assertTrue(log.lastFor(0L, 10_000L, 5L).isEmpty(), "nothing within the window");
    }

    @Test
    @DisplayName("a listener that throws does not stop the others, and a reset empties the log")
    void robust() {
        TractorGroupCueLog log = new TractorGroupCueLog();
        List<TractorGroupCueLog.Heard> heard = new ArrayList<>();
        log.subscribe(cue -> {
            throw new IllegalStateException("bad listener");
        });
        log.subscribe(heard::add);
        log.accept(cue(TractorGroupEventKind.SNAP, 1L, 1L), 1L);
        assertEquals(1, heard.size());
        log.reset();
        assertTrue(log.recent().isEmpty());
    }
}
