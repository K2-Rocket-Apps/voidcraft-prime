package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.surface.HullSurfaceIndex;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #661: {@code surface <ship> demand|query} and {@code inspect surface <ship>} against the developer harness's
 * plate ship: not held until demanded, then coverage, staleness, memory and cost, and a query's counts, never cells.
 */
class DevSurfaceTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @Test
    @DisplayName("inspect surface reports not held, then full coverage once demanded and read; query counts its box")
    void inspectAndQuery() {
        harness.ships().sectionReads(true);
        DevCommandContext ctx = harness.context();
        assertThrows(DevCommandException.class, () -> DevSurface.inspect(ctx, harness.ship()),
                "no index composed yet");
        HullSurfaceIndex index = new HullSurfaceIndex(ctx.shipDirectory(), harness.ships().blocks());
        harness.ships().blocks().addStructureListener(index);
        ctx.attachSurfaceIndex(index);
        List<String> before = DevSurface.inspect(ctx, harness.ship());
        assertTrue(before.get(1).contains("not held"), before.toString());

        ShipHandle handle = ctx.shipDirectory().resolve(harness.ship()).orElseThrow();
        String demanded = DevSurface.run(ctx, handle, "demand", "0 0 0");
        assertTrue(demanded.contains("demanded"), demanded);
        for (int i = 0; i < 5; i++) {
            index.tick(ctx.tick());
        }
        List<String> lines = DevSurface.inspect(ctx, harness.ship());
        String coverage = lines.stream().filter(l -> l.startsWith("coverage:")).findFirst().orElseThrow();
        assertTrue(coverage.matches("coverage: (\\d+) of \\1 sections read \\(100\\.0%\\).*"), coverage);
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("staleness: revision 0 of 0")), lines.toString());
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("memory: ")), lines.toString());
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("cost: ")), lines.toString());
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("bounds: CURRENT")), lines.toString());

        String answer = DevSurface.run(ctx, handle, "query", "0 0 0");
        assertTrue(answer.contains(": CURRENT,"), answer);
        assertTrue(answer.contains("unknown=0"), answer);
        assertTrue(answer.contains("exterior="), answer);
        assertEquals(1, index.queries());
        assertThrows(DevCommandException.class, () -> DevSurface.run(ctx, handle, "query", "1 2"));
        assertThrows(DevCommandException.class, () -> DevSurface.run(ctx, handle, "rescan", ""));
    }
}
