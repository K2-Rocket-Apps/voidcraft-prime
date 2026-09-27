package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConsoleRowFlowTest {

    /** Six pixels a character, as the client font's average glyph. */
    private static final ConsoleRowFlow.Measure MONO = new ConsoleRowFlow.Measure() {
        @Override
        public int width(String text) {
            return 6 * text.length();
        }

        @Override
        public String cut(String text, int width) {
            return text.substring(0, Math.min(text.length(), width / 6));
        }
    };

    private static List<String> contact(int n) {
        return List.of("Contact c-" + n + " — conf 82% age 14t CLASSIFIED/IDENTIFIED prog 40% unc 2/5",
                "  hull mass 1,927 t, beam turret, torpedo launcher, point defense");
    }

    private static List<List<String>> contacts(int count) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(contact(i + 1));
        }
        return out;
    }

    @Test
    @DisplayName("no row is wider than the section and there are never more rows than it has")
    void everyRowFits() {
        for (int count = 0; count <= 9; count++) {
            for (int maxRows = 1; maxRows <= 8; maxRows++) {
                List<String> rows = ConsoleRowFlow.flow(contacts(count), maxRows, 280, MONO, n -> "+" + n + " more");
                assertTrue(rows.size() <= maxRows, count + " contacts in " + maxRows + " rows gave " + rows);
                for (String row : rows) {
                    assertTrue(MONO.width(row) <= 280, "row too wide: " + row);
                }
            }
        }
    }

    @Test
    @DisplayName("a long line is cut and ends in an ellipsis")
    void aLongLineEndsInAnEllipsis() {
        List<String> rows = ConsoleRowFlow.flow(contacts(1), 2, 120, MONO, n -> "+" + n);
        assertEquals(2, rows.size());
        assertTrue(rows.get(0).endsWith(ConsoleRowFlow.ELLIPSIS), rows.get(0));
        assertTrue(rows.get(0).startsWith("Contact c-1"), rows.get(0));
    }

    @Test
    @DisplayName("entries are shown whole, and the last row counts the rest")
    void theLastRowCountsTheRest() {
        List<String> rows = ConsoleRowFlow.flow(contacts(5), 7, 1000, MONO, n -> "+" + n + " more");
        assertEquals(List.of(contact(1).get(0), contact(1).get(1), contact(2).get(0), contact(2).get(1),
                contact(3).get(0), contact(3).get(1), "+2 more"), rows);
    }

    @Test
    @DisplayName("everything shown when it fits, with no count row")
    void everythingFits() {
        List<String> rows = ConsoleRowFlow.flow(contacts(3), 7, 1000, MONO, n -> "+" + n + " more");
        assertEquals(6, rows.size());
        assertTrue(rows.stream().noneMatch(r -> r.startsWith("+")));
    }

    @Test
    @DisplayName("the last entry may use the row a count would have needed")
    void theLastEntryUsesTheLastRow() {
        List<List<String>> entries = List.of(List.of("a", "b"), List.of("c", "d"), List.of("e", "f"));
        assertEquals(List.of("a", "b", "c", "d", "e", "f"), ConsoleRowFlow.flow(entries, 6, 100, MONO, n -> "+" + n));
        assertEquals(List.of("a", "b", "c", "d", "+1"), ConsoleRowFlow.flow(entries, 5, 100, MONO, n -> "+" + n));
    }

    @Test
    @DisplayName("a section too small for one entry shows what it can, then counts the rest")
    void aTinySection() {
        List<List<String>> entries = List.of(List.of("a", "b", "c"), List.of("d"));
        assertEquals(List.of("a", "+1"), ConsoleRowFlow.flow(entries, 2, 100, MONO, n -> "+" + n));
        assertEquals(List.of("+2"), ConsoleRowFlow.flow(entries, 1, 100, MONO, n -> "+" + n));
        assertEquals(List.of("a", "b"),
                ConsoleRowFlow.flow(List.of(List.of("a", "b", "c")), 2, 100, MONO, n -> "+" + n));
    }
}
