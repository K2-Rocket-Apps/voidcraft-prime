package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.DamageControlPresentation;
import dev.voidcraft.contract.bridge.DamageControlBreachRow;
import dev.voidcraft.contract.bridge.DamageControlBulkheadRow;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Damage Control words a position as the ship's own sides, measured from the seat's console — never
 * as a shipyard cell like {@code (-28671990, 66, 12290046)}.
 */
class DamageControlPositionTest {

    @Test
    @DisplayName("an offset is worded fore/aft, port/starboard, up/down, leaving out a zero axis")
    void wordsTheShipsOwnAxes() {
        ConsoleText full = DamageControlPresentation.position(3, -1, 12);
        assertEquals("voidcraft.damagecontrol.position.three", full.key());
        assertEquals(List.of(ConsoleText.of("voidcraft.damagecontrol.axis.fwd", 12L),
                ConsoleText.of("voidcraft.damagecontrol.axis.port", 3L),
                ConsoleText.of("voidcraft.damagecontrol.axis.down", 1L)), full.args());

        ConsoleText astern = DamageControlPresentation.position(-2, 0, -7);
        assertEquals("voidcraft.damagecontrol.position.two", astern.key());
        assertEquals(List.of(ConsoleText.of("voidcraft.damagecontrol.axis.aft", 7L),
                ConsoleText.of("voidcraft.damagecontrol.axis.stbd", 2L)), astern.args());

        assertEquals(ConsoleText.of("voidcraft.damagecontrol.position.one",
                ConsoleText.of("voidcraft.damagecontrol.axis.up", 4L)), DamageControlPresentation.position(0, 4, 0));
        assertEquals(ConsoleText.of("voidcraft.damagecontrol.position.here"),
                DamageControlPresentation.position(0, 0, 0));
    }

    @Test
    @DisplayName("breach and door lines carry the worded position, and every key they use exists")
    void sectionLinesUseThePosition() throws Exception {
        DamageControlStationProjection hurt = new DamageControlStationProjection(true, List.of(), 0,
                List.of(new DamageControlBreachRow(3, -1, 12, true)), 1,
                List.of(new DamageControlBulkheadRow(0, 0, -4, false, BulkheadOutcome.AUTOMATIC_CLOSED)),
                List.of(), 0);
        ConsoleText breach = DamageControlPresentation.breaches(hurt, 3).get(0).text();
        assertEquals("voidcraft.damagecontrol.hull_breach_venting", breach.key());
        assertEquals(List.of(DamageControlPresentation.position(3, -1, 12)), breach.args());
        ConsoleText door = DamageControlPresentation.bulkheads(hurt, 3).get(0).text();
        assertEquals(DamageControlPresentation.position(0, 0, -4), door.args().get(0));

        JsonObject lang = SystemsFixtures.lang();
        Set<String> missing = new TreeSet<>();
        for (ConsoleText text : List.of(breach, door, DamageControlPresentation.position(-1, 1, -1),
                DamageControlPresentation.position(1, -1, 1), DamageControlPresentation.position(0, 0, 0),
                DamageControlPresentation.position(1, 0, 0), DamageControlPresentation.position(1, 1, 0))) {
            SystemsFixtures.collectMissing(text, lang, missing);
        }
        assertTrue(missing.isEmpty(), "missing lang keys: " + missing);
        assertEquals("%s %s — severity %s%%", lang.get("voidcraft.damagecontrol.task_line").getAsString(),
                "the task line takes the worded position, not three raw coordinates");
    }
}
