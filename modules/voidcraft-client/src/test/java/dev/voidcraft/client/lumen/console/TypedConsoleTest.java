package dev.voidcraft.client.lumen.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.computer.ToolSchema;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The typed console: every tool by name, no model (ADR-0136 D13). */
class TypedConsoleTest {

    private static final List<LumenToolEntry> TOOLS = List.of(
            entry("helm_set_throttle", true, ToolSchema.object()
                    .integer("percent", "throttle", 0, 100, true).build().toJson()),
            entry("shields_power", true, ToolSchema.object().bool("on", "raise", true).build().toJson()),
            entry("announce_shipwide", false, ToolSchema.object().string("text", "what", 280, true).build().toJson()),
            entry("autopilot_order", true, ToolSchema.object()
                    .choice("mode", "mode", List.of("hold", "follow"), true)
                    .number("standoff_m", "standoff", 10, 2000, false).build().toJson()),
            entry("helm_status", true, ToolSchema.none().toJson()));

    private static LumenToolEntry entry(String name, boolean available, String schema) {
        return new LumenToolEntry(name, "does " + name, LumenToolKind.ACTION, available,
                available ? "" : "needs COMMAND", schema);
    }

    private static TypedConsole.Parsed parse(String line) {
        return TypedConsole.parse(line, TOOLS);
    }

    @Test
    @DisplayName("values are typed from the tool's schema")
    void typedValues() {
        assertEquals(new TypedConsole.Parsed.Call("helm_set_throttle", "{\"percent\":40}"),
                parse("helm_set_throttle percent=40"));
        assertEquals(new TypedConsole.Parsed.Call("helm_set_throttle", "{\"percent\":40}"),
                parse("helm_set_throttle 40"), "one required argument may be given alone");
        assertEquals(new TypedConsole.Parsed.Call("shields_power", "{\"on\":true}"), parse("shields_power on=yes"));
        assertEquals(new TypedConsole.Parsed.Call("autopilot_order", "{\"mode\":\"follow\",\"standoff_m\":80.5}"),
                parse("/autopilot_order mode=follow standoff_m=80.5"));
        assertEquals(new TypedConsole.Parsed.Call("announce_shipwide", "{\"text\":\"all hands, brace\"}"),
                parse("announce_shipwide text=\"all hands, brace\""));
        assertEquals(new TypedConsole.Parsed.Call("helm_status", "{}"), parse("helm_status"));
        assertEquals(new TypedConsole.Parsed.Call("helm_status", "{}"), parse("helm_st"), "a unique prefix is enough");
        assertEquals(new TypedConsole.Parsed.Call("autopilot_order", "{\"mode\":\"hold\"}"),
                parse("autopilot_order {\"mode\":\"hold\"}"));
    }

    @Test
    @DisplayName("wrong lines are refused by name, before anything is sent")
    void refusals() {
        assertTrue(parse("helm_set_throttle percent=forty") instanceof TypedConsole.Parsed.Error error
                && error.message().contains("whole number"));
        assertTrue(parse("shields_power on=maybe") instanceof TypedConsole.Parsed.Error);
        assertTrue(parse("helm_set_throttle speed=4") instanceof TypedConsole.Parsed.Error error
                && error.message().contains("no argument named 'speed'"));
        assertTrue(parse("autopilot_order follow 80") instanceof TypedConsole.Parsed.Error);
        assertTrue(parse("helm") instanceof TypedConsole.Parsed.Error error && error.message().startsWith("Which"),
                "an ambiguous prefix asks which");
        assertTrue(parse("warp_core_breach") instanceof TypedConsole.Parsed.Error);
        assertTrue(parse("announce_shipwide text=\"unclosed") instanceof TypedConsole.Parsed.Error);
        assertTrue(parse("autopilot_order {not json") instanceof TypedConsole.Parsed.Error);
        assertTrue(parse("") instanceof TypedConsole.Parsed.Error);
    }

    @Test
    @DisplayName("help lists every tool, marks the unavailable ones, and describes one in full")
    void help() {
        assertTrue(parse("help") instanceof TypedConsole.Parsed.Help help
                && help.text().contains("(announce_shipwide)") && help.text().contains("  helm_status"));
        assertTrue(parse("help autopilot_order") instanceof TypedConsole.Parsed.Help help
                && help.text().contains("mode (string: hold | follow, required)")
                && help.text().contains("standoff_m (number)"));
        assertTrue(parse("? announce") instanceof TypedConsole.Parsed.Help help
                && help.text().contains("Not available now: needs COMMAND"));
    }

    @Test
    @DisplayName("answers read as lines a player can follow")
    void resultText() {
        List<String> lines = ResultText.lines(LumenToolStatus.REFUSED,
                "{\"reason\":\"DOMAIN_CLAIMED\",\"explanation\":\"The Captain has claimed that console.\","
                        + "\"asked\":{\"percent\":40},\"faces\":[1,2,3],\"healthy\":true,\"note\":null}");
        assertEquals("Refused", lines.get(0));
        assertEquals("The Captain has claimed that console.", lines.get(1));
        assertTrue(lines.contains("  reason: DOMAIN_CLAIMED"));
        assertTrue(lines.contains("  asked:"));
        assertTrue(lines.contains("    percent: 40"));
        assertTrue(lines.contains("  faces: 1, 2, 3"));
        assertTrue(lines.contains("  healthy: yes"));
        assertTrue(lines.contains("  note: none"));
        StringBuilder big = new StringBuilder("{");
        for (int i = 0; i < 200; i++) {
            big.append(i == 0 ? "" : ",").append("\"k").append(i).append("\":").append(i);
        }
        assertTrue(ResultText.lines(LumenToolStatus.OK, big.append('}').toString()).size()
                <= ResultText.MAX_LINES + 1);
    }
}
