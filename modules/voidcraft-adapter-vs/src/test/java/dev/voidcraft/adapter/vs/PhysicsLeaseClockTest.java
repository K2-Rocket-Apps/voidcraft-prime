package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import org.junit.jupiter.api.Test;

class PhysicsLeaseClockTest {

    @Test
    void nativeTicketsSurviveSlowerSimulationAndLiveScaleChanges() throws ReflectiveOperationException {
        int carried = 0;
        var key = new ShipKey(1L);
        var record = new VsShipRecord(key, 7L, new DimensionKey("minecraft", "overworld"), 2, new TickStamp(0));
        var rect = new ShipPhysicsResidency.ChunkRect(0, 0, 19, 0);
        // Use Minecraft's actual expiration predicate, including on skipped ticks.
        var create = Ticket.class.getDeclaredConstructor(TicketType.class, int.class, Object.class);
        var renew = Ticket.class.getDeclaredMethod("setCreatedTick", long.class);
        var expires = Ticket.class.getDeclaredMethod("timedOut", long.class);
        create.setAccessible(true);
        renew.setAccessible(true);
        expires.setAccessible(true);
        var tickets = new ArrayList<Ticket<?>>();
        for (int i = 0; i < 40; i++) {
            tickets.add(create.newInstance(VsShipAdapter.PHYSICS_RESIDENCY_TICKET, 32, key));
        }
        assertFalse((boolean) expires.invoke(tickets.get(0), 60L));
        assertTrue((boolean) expires.invoke(tickets.get(0), 61L));
        int calls = 0;
        for (int now = 1; now <= 1201; now++) {
            // Independent admission schedule in thousandths (ADR-0059 D1).
            int scale = now < 202 ? 1000 : now < 402 ? 250 : now < 802 ? 100 : now < 1002 ? 333 : 1000;
            for (int i = 0; i < tickets.size(); i++) {
                assertFalse((boolean) expires.invoke(tickets.get(i), (long) now),
                        "expired ticket " + i + " before server tick " + now);
            }
            carried += scale;
            if (carried < 1000) continue;
            carried -= 1000;
            record.beginResidency(now);
            int count = 0;
            for (int x = 0; x < 20; x++) {
                if (record.renewShipyard(x, -20)) {
                    renew.invoke(tickets.get(x), (long) now);
                    count++;
                }
                if (record.renewWorld(x, 0)) {
                    renew.invoke(tickets.get(x + 20), (long) now);
                    count++;
                }
            }
            record.worldFootprint(rect);
            if (now > 1) assertTrue(count <= 20, "renewal burst " + count);
            calls += count;
        }
        assertEquals(40 + 1200 * 2, calls);
    }

    @Test
    void enteringColumnsDoNotWaitForTheirPhaseAndAnInterruptedLeaseIsReacquired() {
        var record = new VsShipRecord(new ShipKey(1L), 7L, new DimensionKey("minecraft", "overworld"),
                2, new TickStamp(0));
        var both = new ShipPhysicsResidency.ChunkRect(0, 0, 1, 0);
        record.beginResidency(10);
        assertTrue(record.renewShipyard(0, 0));
        assertTrue(record.renewShipyard(1, 0));
        record.worldFootprint(both);
        record.beginResidency(14);
        assertFalse(record.renewWorld(0, 0));
        assertFalse(record.renewShipyard(0, 0));
        record.worldFootprint(new ShipPhysicsResidency.ChunkRect(0, 0, 0, 0));
        record.beginResidency(18);
        assertTrue(record.renewWorld(1, 0));
        assertTrue(record.renewShipyard(1, 0));
        record.worldFootprint(both);
        record.beginResidency(28);
        // The scheduled tick (27) passed during a skipped simulation tick.
        assertTrue(record.renewWorld(1, 0));
        assertTrue(record.renewShipyard(1, 0));
        record.beginResidency(29);
        assertFalse(record.renewWorld(1, 0));
        assertFalse(record.renewShipyard(1, 0));
        record.beginResidency(Integer.MIN_VALUE);
        assertTrue(record.renewWorld(1, 0));
        assertTrue(record.renewShipyard(1, 0));
    }
}
