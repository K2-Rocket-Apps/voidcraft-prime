package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.content.ActivationEvent;
import dev.voidcraft.domain.content.ActivationSnapshot;
import dev.voidcraft.domain.content.BudgetedPlacer;
import dev.voidcraft.domain.content.StructureAudit;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ActivationCause;
import dev.voidcraft.model.content.ActivationState;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ObjectState;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The lines {@code scripts/space-realization-smoke.sh} parses are pinned here, exactly. */
class SpaceActivityReportTest {

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static ActivationSnapshot snapshot() {
        Map<ActivationCause, Long> counters = new EnumMap<>(ActivationCause.class);
        counters.put(ActivationCause.PLAYER_RANGE, 3L);
        counters.put(ActivationCause.CAP_DEFERRED, 1L);
        counters.put(ActivationCause.CAP_EVICTED, 2L);
        return new ActivationSnapshot(1_234L, List.of(
                new ActivationSnapshot.EntryView(key("cradle_station"), ContentClass.STATION, ActivationState.ACTIVE,
                        ActivationCause.PLAYER_RANGE, "its blocks are in the world", 1_100L, 25, 25, Optional.empty(),
                        true, false),
                new ActivationSnapshot.EntryView(key("first_rock"), ContentClass.ASTEROID,
                        ActivationState.ACTIVATING, ActivationCause.BUDGET_BACKLOG, "realizing", 1_200L, 9, 4,
                        Optional.of(new BudgetedPlacer.Progress(1_200L, 45_000L, 600L)), false, false),
                new ActivationSnapshot.EntryView(key("second_rock"), ContentClass.ASTEROID,
                        ActivationState.DEFERRED, ActivationCause.CAP_DEFERRED, "needs 1 of 1 object slots", 1_210L,
                        0, 0, Optional.empty(), false, false)),
                counters, 32, 2, 1, 34, 512, 1, 2_048, 2_048, 123_456L, 234_567L, 3, 65_536, 1, 1, 0, 77L,
                List.of(new ActivationEvent(1_210L, key("second_rock"), ActivationState.DISTANT,
                        ActivationState.DEFERRED, ActivationCause.CAP_DEFERRED, "needs 1 of 1 object slots")));
    }

    @Test
    @DisplayName("the summary, placer and cause lines have a fixed shape with every cause named, zeros included")
    void summaryLines() {
        List<String> lines = SpaceActivityReport.lines(snapshot());
        assertEquals("space activity: tick=1234 held=2/32 deferred=1 chunks=34/512 records=3/65536 realized=1 "
                + "modified=1 unappliedGenerations=0", lines.get(0));
        assertEquals("space placer: backlog=1 budget=2048 maxPerTick=2048 placed=123456 examined=234567 "
                + "renewalSets=77", lines.get(1));
        assertEquals("space causes: PLAYER_RANGE=3 HULL_RANGE=0 GRACE=0 HYSTERESIS=0 CAP_DEFERRED=1 CAP_EVICTED=2 "
                + "BUDGET_BACKLOG=0 CHUNKS_NOT_RESIDENT=0 STATE_CAP=0 RESTORED_FROM_SAVE=0 ADMISSION_REFUSED=0 "
                + "OCCUPIED=0 BAND_NOT_IN_DIMENSION=0 TRANSPORT_DESTINATION=0", lines.get(2));
    }

    @Test
    @DisplayName("each tracked object is one line: key, class, state, cause, since, chunks, realized, modified, job")
    void entryLines() {
        List<String> lines = SpaceActivityReport.lines(snapshot());
        assertEquals("  voidcraft:cradle_station station ACTIVE PLAYER_RANGE since=1100 chunks=25 resident=25 "
                + "realized=true modified=false job=- : its blocks are in the world", lines.get(3));
        assertEquals("  voidcraft:first_rock asteroid ACTIVATING BUDGET_BACKLOG since=1200 chunks=9 resident=4 "
                + "realized=false modified=false job=1200/45000 placed=600 : realizing", lines.get(4));
        assertEquals("  voidcraft:second_rock asteroid DEFERRED CAP_DEFERRED since=1210 chunks=0 resident=0 "
                + "realized=false modified=false job=- : needs 1 of 1 object slots", lines.get(5));
    }

    @Test
    @DisplayName("the object lines are bounded: the held first, then the deferred, and the rest are counted, not "
            + "listed")
    void entryLinesAreBounded() {
        List<ActivationSnapshot.EntryView> many = new java.util.ArrayList<>();
        for (int i = 0; i < 130; i++) {
            boolean deferred = i < 120;
            many.add(new ActivationSnapshot.EntryView(key(String.format("rock_%03d", i)), ContentClass.ASTEROID,
                    deferred ? ActivationState.DEFERRED : ActivationState.ACTIVE,
                    deferred ? ActivationCause.CAP_DEFERRED : ActivationCause.PLAYER_RANGE, "", 1L, 0, 0,
                    Optional.empty(), false, false));
        }
        ActivationSnapshot base = snapshot();
        ActivationSnapshot crowded = new ActivationSnapshot(base.tick(), many, base.counters(), 32, 10, 120, 0, 512, 0,
                2_048, 0, 0L, 0L, 0, 65_536, 0, 0, 0, 0L, List.of());
        List<String> lines = SpaceActivityReport.lines(crowded);
        long listed = lines.stream().filter(line -> line.startsWith("  voidcraft:rock_")).count();
        assertEquals(SpaceActivityReport.MAX_ENTRY_LINES, listed);
        assertTrue(lines.get(3).contains("rock_120") && lines.get(3).contains(" ACTIVE "),
                "the held come first: " + lines.get(3));
        assertTrue(lines.contains("  ... and 30 more objects, not listed"), lines.toString());
    }

    @Test
    @DisplayName("the last events follow, each with its states and cause, so a deferral and an eviction are visible")
    void eventLines() {
        List<String> lines = SpaceActivityReport.lines(snapshot());
        assertEquals("space events: 1 recent", lines.get(6));
        assertEquals("  1210 voidcraft:second_rock DISTANT->DEFERRED CAP_DEFERRED needs 1 of 1 object slots",
                lines.get(7));
        assertEquals(8, lines.size());
    }

    @Test
    @DisplayName("a verify line says what was expected, present, missing and unloaded, or why it could not")
    void verifyLines() {
        ObjectState record = new ObjectState(key("cradle_station"), true, false, 40, 5L, 1, 2, 3);
        assertEquals("space verify voidcraft:cradle_station: expected=5562 present=5562 missing=0 unloaded=0 "
                + "realized=true modified=false",
                SpaceActivityReport.verify(key("cradle_station"), new dev.voidcraft.replication.space.SpaceSkyService
                        .AuditReport(true, "", Optional.of(record),
                        Optional.of(new StructureAudit.Audit(5_562, 5_562, 0, 0, false)))));
        assertEquals("space verify voidcraft:x: no such object: voidcraft:x",
                SpaceActivityReport.verify(key("x"), new dev.voidcraft.replication.space.SpaceSkyService
                        .AuditReport(false, "no such object: voidcraft:x", Optional.empty(), Optional.empty())));
        assertTrue(SpaceActivityReport.verify(key("y"), new dev.voidcraft.replication.space.SpaceSkyService
                .AuditReport(true, "the object's box is over the limit of 10 cells", Optional.of(record),
                Optional.of(new StructureAudit.Audit(0, 0, 0, 0, true)))).contains("over the limit"));
    }
}
