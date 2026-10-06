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
    @DisplayName("a key with a newline in it is escaped, so a refusal cannot forge a line")
    void refusalKeysAreEscaped() {
        List<ContentCatalog.Refusal> hostile = List.of(new ContentCatalog.Refusal("type",
                new CelestialKey("op", "r\n[ERROR] forged"), SpaceFaultCode.KEY_NOT_REPLICABLE,
                "key is not replicable"));
        for (String line : ReloadReport.refusalLines(hostile, 20)) {
            assertTrue(line.chars().noneMatch(c -> c < 0x20), line);
        }
    }

    @Test
    @DisplayName("the reply says what happened, then what the file lost, then what the catalog refused")
    void replyOrder() {
        List<String> reply = ReloadReport.reply(true, List.of("test: regions[0] was dropped: no colon"), refusals(1),
                "space content: types=1");
        assertEquals("content reloaded", reply.get(0));
        assertTrue(reply.get(1).startsWith("file: "), reply.get(1));
        assertTrue(reply.get(1).contains("regions[0] was dropped"), reply.get(1));
        assertTrue(reply.get(2).startsWith("refused region op:r0"), reply.get(2));
        assertEquals("space content: types=1", reply.get(3));
    }

    @Test
    @DisplayName("a reload that was not applied says so, and still shows what the parser dropped")
    void notAppliedShowsTheDrops() {
        // The second review found the reply showed catalog refusals only, so a file the parser had emptied
        // was answered with 'content reloaded' and no explanation.
        List<String> reply = ReloadReport.reply(false, List.of("test: regions[0] was dropped: no colon"), List.of(),
                "space content: types=1");
        assertTrue(reply.get(0).startsWith("content NOT applied"), reply.get(0));
        assertTrue(reply.get(1).contains("regions[0] was dropped"), reply.get(1));
    }

    @Test
    @DisplayName("thousands of dropped elements are capped too, and point at the log")
    void dropsAreCapped() {
        List<String> drops = new ArrayList<>();
        for (int i = 0; i < 5_000; i++) {
            drops.add("test: regions[" + i + "] was dropped: no colon");
        }
        List<String> reply = ReloadReport.reply(true, drops, List.of(), "status");
        assertEquals(1 + 21 + 1, reply.size(), "the verdict, 20 drops and a count, and the status");
        assertTrue(reply.get(21).contains("4980 more") && reply.get(21).contains("server log"), reply.get(21));
    }

    @Test
    @DisplayName("exactly the cap prints them all and no summary line")
    void atTheCap() {
        assertEquals(20, ReloadReport.refusalLines(refusals(20), 20).size());
    }
}
