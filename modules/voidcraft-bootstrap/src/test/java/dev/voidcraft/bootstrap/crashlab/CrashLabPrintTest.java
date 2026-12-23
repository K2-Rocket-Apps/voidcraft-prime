package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** P2-12: the print has every column for every ship and names its table. No number in it is judged. */
class CrashLabPrintTest {

    @ParameterizedTest
    @ValueSource(strings = {"today", "A", "B", "C"})
    void everyColumnIsFilled(String version) {
        complete(LabTables.named(version), List.of("shuttle", "halcyon", "endeavour3", "raider"));
    }

    @Tag(Crashes.LONG)
    @Test
    void everyColumnIsFilledForEveryShip() {
        complete(LabTables.named(LabTables.TODAY), LabShips.names());
    }

    private static void complete(MaterialTable table, List<String> ships) {
        String text = CrashLabPrint.ships(table, ships);
        System.out.print(text);
        List<String> lines = text.lines().toList();
        assertTrue(lines.get(0).contains(table.label()), lines.get(0));
        assertEquals(ships.size() + 2, lines.size(), text);
        for (int index = 0; index < ships.size(); index++) {
            String line = lines.get(index + 2);
            assertTrue(line.startsWith(ships.get(index) + " "), text);
            assertTrue(line.contains(" yes ") || line.contains(" no, sinks "), () -> "floats or not? " + line);
            assertTrue(line.matches(".* \\d+\\.\\d  (yes|no, leans .* degrees|she sinks)"),
                    () -> "lift in g, and what she does afloat? " + line);
        }
        assertFalse(text.contains("not known yet"), () -> "columns nobody works out yet\n" + text);
    }

    @Test
    void theCrashesOfEveryVersionStandSideBySide() {
        String text = CrashLabPrint.crashes(LabTables.NAMES);
        System.out.print(text);
        assertEquals(2 + 2 * LabTables.NAMES.size(), text.lines().count(), text);
        assertFalse(text.contains("WENT_THROUGH"), () -> "no crash took place\n" + text);
    }
}
