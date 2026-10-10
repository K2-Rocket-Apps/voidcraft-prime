package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D8 and D12: the one cap on durable records, which object state, discoveries and vessel bindings all count
 * against.
 */
class RecordCapTest {

    @Test
    @DisplayName("used is the sum of every holder, now and as they change")
    void usedIsTheSum() {
        RecordCap cap = new RecordCap(10);
        AtomicInteger states = new AtomicInteger(3);
        AtomicInteger discoveries = new AtomicInteger(4);
        cap.add(states::get);
        cap.add(discoveries::get);
        assertEquals(7, cap.used());
        discoveries.set(6);
        assertEquals(9, cap.used());
    }

    @Test
    @DisplayName("there is room until the holders fill the capacity, and again when one shrinks")
    void roomComesAndGoes() {
        RecordCap cap = new RecordCap(5);
        AtomicInteger records = new AtomicInteger(4);
        cap.add(records::get);
        assertTrue(cap.hasRoom());
        records.set(5);
        assertFalse(cap.hasRoom());
        records.set(7);
        assertFalse(cap.hasRoom(), "a cap lowered below what is held admits nothing and drops nothing");
        records.set(2);
        assertTrue(cap.hasRoom());
    }

    @Test
    @DisplayName("a capacity below one is refused, and a changed capacity takes effect at once")
    void capacity() {
        assertThrows(IllegalArgumentException.class, () -> new RecordCap(0));
        RecordCap cap = new RecordCap(2);
        cap.add(() -> 2);
        assertFalse(cap.hasRoom());
        cap.setCapacity(3);
        assertTrue(cap.hasRoom());
        assertEquals(3, cap.capacity());
        assertThrows(IllegalArgumentException.class, () -> cap.setCapacity(0));
    }
}
