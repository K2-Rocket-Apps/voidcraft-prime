package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.SpaceFaultCode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What the reload command prints: bounded, however many things a file got wrong. */
class ReloadReportTest {

    private static List<ContentCatalog.Refusal> refusals(int count) {
        List<ContentCatalog.Refusal> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(new ContentCatalog.Refusal("region", new CelestialKey("op", "r" + i),
                    SpaceFaultCode.UNKNOWN_TYPE, "no admitted type op:t"));
        }
        return list;
    }

    @Test
    @DisplayName("a few refusals are each printed, and none is summarised away")
    void fewAreAllShown() {
        List<String> lines = ReloadReport.refusalLines(refusals(3), 20);
        assertEquals(3, lines.size());
        assertTrue(lines.get(0).startsWith("refused region op:r0: UNKNOWN_TYPE: no admitted type op:t"), lines.get(0));
    }

    @Test
    @DisplayName("thousands of refusals print the first few and a count that points at the log")
    void manyAreCapped() {
        // A review found one chat line per refusal, which a 1 MiB file turns into some 15,000 lines.
        List<String> lines = ReloadReport.refusalLines(refusals(15_000), 20);
        assertEquals(21, lines.size());
        assertTrue(lines.get(20).contains("14980 more"), lines.get(20));
        assertTrue(lines.get(20).contains("server log"), lines.get(20));
    }

    @Test
    @DisplayName("exactly the cap prints them all and no summary line")
    void atTheCap() {
        assertEquals(20, ReloadReport.refusalLines(refusals(20), 20).size());
    }
}
