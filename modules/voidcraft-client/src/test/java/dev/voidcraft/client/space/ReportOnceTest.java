package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A problem worth saying once per connection, and not once per packet. */
class ReportOnceTest {

    @Test
    @DisplayName("the first ask is yes, every later one is no, and a reset makes it yes again")
    void onceUntilReset() {
        ReportOnce once = new ReportOnce();
        assertTrue(once.first());
        assertFalse(once.first());
        assertFalse(once.first());
        once.reset();
        assertTrue(once.first(), "a new connection gets its own report");
        assertFalse(once.first());
    }
}
