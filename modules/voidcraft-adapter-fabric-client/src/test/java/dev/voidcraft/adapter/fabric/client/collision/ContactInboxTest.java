package dev.voidcraft.adapter.fabric.client.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ContactInboxTest {
    @Test
    void takeTheCompletePrefixAtFramePreparationEvenIfTheClientTaskQueueIsBusy() {
        var inbox = new ContactInbox(4, 3);
        var seen = new ArrayList<Long>();
        assertTrue(inbox.offer(10, new byte[] {1, 2}));
        assertTrue(inbox.offer(11, new byte[] {3}));
        assertTrue(inbox.drain((when, payload) -> {
            seen.add(when);
            if (when == 10) {
                // Network reception must never wait for the render upload.
                var next = CompletableFuture.supplyAsync(() -> inbox.offer(12, new byte[] {4}));
                assertTrue(next.orTimeout(2, TimeUnit.SECONDS).join());
            }
        }));
        assertEquals(List.of(10L, 11L), seen);
        assertTrue(inbox.drain((when, payload) -> seen.add(when)));
        assertEquals(List.of(10L, 11L, 12L), seen);
    }

    @Test
    void overflowOrDisconnectInvalidatesTheSurveyInsteadOfSkippingOneOpening() {
        for (int size : new int[] {0, 1, 4}) {
            var inbox = new ContactInbox(4, size == 1 ? 1 : 4);
            assertTrue(inbox.offer(3, new byte[] {1}));
            if (size == 0) inbox.close();
            else assertFalse(inbox.offer(4, new byte[size]));
            assertFalse(inbox.drain((time, packet) -> { throw new AssertionError(); }));
            assertFalse(inbox.offer(5, new byte[] {1}));
        }
    }

    @Test
    void aBrokenDecoderCannotResumeAtTheNextDelta() {
        var inbox = new ContactInbox(8, 2);
        inbox.offer(1, new byte[] {1});
        inbox.offer(2, new byte[] {2});
        assertThrows(IllegalArgumentException.class, () -> inbox.drain((time, packet) -> {
            throw new IllegalArgumentException("bad contact");
        }));
        assertFalse(inbox.drain((time, packet) -> { throw new AssertionError(); }));
    }
}
