package dev.voidcraft.adapter.fabric.transporter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A communicator pairs at a core of any class, and not at the other transporter blocks. */
class TransporterIdsTest {

    @Test
    @DisplayName("the three cores are cores, and a pad, a buffer, and a projector are not")
    void coresOnly() {
        assertTrue(TransporterIds.isCore(TransporterIds.CORE));
        assertTrue(TransporterIds.isCore(TransporterIds.CORE_LIGHT));
        assertTrue(TransporterIds.isCore(TransporterIds.CORE_CAPITAL));
        assertFalse(TransporterIds.isCore(TransporterIds.PAD));
        assertFalse(TransporterIds.isCore(TransporterIds.BUFFER));
        assertFalse(TransporterIds.isCore(TransporterIds.BUFFER_CAPITAL));
        assertFalse(TransporterIds.isCore(TransporterIds.PROJECTOR));
        assertFalse(TransporterIds.isCore(TransporterIds.COMMUNICATOR));
    }
}
