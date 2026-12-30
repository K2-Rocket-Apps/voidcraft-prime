package dev.voidcraft.adapter.fabric.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.TacticalWirePage;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class TacticalWireAssemblyTest {
    private final TacticalWireAssembly assembly = new TacticalWireAssembly();
    private final ContactToken contact = new ContactToken(1);
    private final TacticalWirePage.Run run = new TacticalWirePage.Run(1, (short) 0, (short) 1, (short) 0,
            (short) 2, (short) 1, (short) 0, 0, 2);

    @Test
    void replacementOfAnAuthorizedGridIsAtomic() {
        var first = new TacticalWirePage(contact, 1, 0, 1, List.of(run));
        assembly.accept(first);
        assembly.accept(new TacticalWirePage(contact, 1, 0, 2, Collections.nCopies(TacticalWirePage.LIMIT, run)));
        assertEquals(first.runs(), assembly.runs());
        assembly.accept(new TacticalWirePage(contact, 1, 1, 2, List.of(run)));
        assertEquals(TacticalWirePage.LIMIT + 1, assembly.runs().size());
        assertEquals(2, assembly.labels());
    }

    @Test
    void changedContactRevisionOrInterruptedTransferDiscardsOldRuns() {
        var start = Collections.nCopies(TacticalWirePage.LIMIT, run);
        var first = new TacticalWirePage(contact, 1, 0, 1, List.of(run));
        assembly.accept(first);
        assembly.accept(new TacticalWirePage(contact, 2, 0, 2, start));
        assertTrue(assembly.runs().isEmpty());
        assembly.accept(first);
        assembly.accept(new TacticalWirePage(new ContactToken(2), 1, 0, 2, start));
        assertTrue(assembly.runs().isEmpty());
        assembly.accept(first);
        assembly.accept(new TacticalWirePage(contact, 1, 1, 2, List.of(run)));
        assertTrue(assembly.runs().isEmpty());
        assertEquals(0, assembly.labels());
    }
}
