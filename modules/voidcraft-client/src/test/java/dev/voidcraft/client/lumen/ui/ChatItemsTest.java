package dev.voidcraft.client.lumen.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.ChatLog;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatItemsTest {

    @Test
    void aToolCallAndItsAnswerAreOneFoldedActivityLine() {
        ChatLog log = new ChatLog();
        log.add(ChatLog.Kind.YOU, "Follow that corvette.");
        log.add(ChatLog.Kind.TOOL, "autopilot_order {\"mode\":\"follow\",\"standoff_m\":80}");
        log.add(ChatLog.Kind.RESULT, "autopilot_order: Done", List.of("Following the corvette.", "  mode: follow"));
        log.add(ChatLog.Kind.LUMEN, "Following the corvette at 80 metres.");
        List<ChatItems.Item> items = ChatItems.of(log.entries());
        assertEquals(3, items.size());
        ChatItems.Item activity = items.get(1);
        assertEquals(ChatItems.Kind.ACTIVITY, activity.kind());
        assertEquals("autopilot order \u00b7 follow, 80", activity.headline());
        assertEquals(ChatItems.Outcome.DONE, activity.outcome());
        assertEquals("Done", activity.outcomeWord());
        assertEquals("", activity.note());
        assertFalse(activity.open(), "what the computer did on its own starts folded");
        assertTrue(activity.detail().contains("mode: follow"));
        assertTrue(activity.detail().contains("standoff m: 80"));
        assertTrue(activity.detail().contains("answer: Done"));
        assertEquals(ChatItems.Kind.LUMEN, items.get(2).kind());
    }

    @Test
    void aRefusalNamesTheShipsReasonUnderTheLine() {
        ChatLog log = new ChatLog();
        log.add(ChatLog.Kind.TOOL, "computer_take_control {\"console\":\"helm\"}");
        log.add(ChatLog.Kind.RESULT, "computer_take_control: Refused",
                List.of("Somebody is sitting at the Helm; ask them.", "  console: helm"));
        ChatItems.Item activity = ChatItems.of(log.entries()).get(0);
        assertEquals(ChatItems.Outcome.REFUSED, activity.outcome());
        assertEquals("Refused", activity.outcomeWord());
        assertEquals("Somebody is sitting at the Helm; ask them.", activity.note());
        assertEquals("computer take control \u00b7 helm", activity.headline());
    }

    @Test
    void aToolThePlayerTypedStaysOpen() {
        ChatLog log = new ChatLog();
        log.add(ChatLog.Kind.YOU, "/sensor");
        log.add(ChatLog.Kind.TOOL, "sensor_contacts {}");
        log.add(ChatLog.Kind.RESULT, "sensor_contacts: OK", List.of("  contacts: 0"));
        ChatItems.Item activity = ChatItems.of(log.entries()).get(1);
        assertTrue(activity.open());
        assertEquals("sensor contacts", activity.headline());
        assertEquals(List.of("answer: OK", "  contacts: 0"), activity.detail());
    }

    @Test
    void aWaitingCallIsExecutingUntilTheShipAnswersOrTheRequestFails() {
        ChatLog log = new ChatLog();
        log.add(ChatLog.Kind.TOOL, "shields_raise {}");
        assertTrue(ChatItems.executing(ChatItems.of(log.entries())));
        log.add(ChatLog.Kind.ERROR, "shields_raise: the request could not reach the ship.");
        List<ChatItems.Item> items = ChatItems.of(log.entries());
        assertEquals(1, items.size(), "the failure finishes the call rather than adding a line");
        assertEquals(ChatItems.Outcome.FAILED, items.get(0).outcome());
        assertEquals("the request could not reach the ship.", items.get(0).note());
        assertFalse(ChatItems.executing(items));
    }

    @Test
    void aLongTechnicalErrorShowsItsFirstLineAndKeepsTheRestBehindDetails() {
        String stderr = "Voice recognition unavailable: incompatible speech runtime.\n"
                + "C:\\voidcraft\\lumen\\bin\\sherpa\\sherpa-onnx-offline.exe --tokens=... exited 3221225781\n"
                + "    at dev.voidcraft.client.lumen.voice.SherpaProcess.run(SherpaProcess.java:88)";
        ChatLog log = new ChatLog();
        log.add(ChatLog.Kind.ERROR, stderr);
        ChatItems.Item error = ChatItems.of(log.entries()).get(0);
        assertEquals(ChatItems.Kind.ERROR, error.kind());
        assertEquals("Voice recognition unavailable: incompatible speech runtime.", error.headline());
        assertTrue(error.expandable());
        assertEquals(3, error.detail().size());
        assertFalse(error.open());
    }

    @Test
    void aVeryLongSentenceIsCutAtASentenceOrAWord() {
        String text = "The local model did not start because the runtime could not find its libraries. "
                + "Look in the log for the exact command and the program's own words about what went wrong there.";
        String headline = ChatItems.headline(text);
        assertEquals("The local model did not start because the runtime could not find its libraries.", headline);
        String unbroken = "word ".repeat(60).strip();
        String cut = ChatItems.headline(unbroken);
        assertTrue(cut.length() <= ChatItems.MAX_HEADLINE_CHARS && cut.endsWith("\u2026"), cut);
    }

    @Test
    void theNoticeThatAnswersWhatThePlayerTypedStaysOpen() {
        ChatLog log = new ChatLog();
        log.add(ChatLog.Kind.YOU, "help");
        log.add(ChatLog.Kind.NOTICE, "Help", List.of("help    list every tool", "sensor_contacts"));
        log.add(ChatLog.Kind.NOTICE, "Conversation cleared.");
        List<ChatItems.Item> items = ChatItems.of(log.entries());
        assertTrue(items.get(1).open());
        assertEquals(2, items.get(1).detail().size());
        assertFalse(items.get(2).open());
        assertFalse(items.get(2).expandable());
    }

    @Test
    void anAnswerWithNoCallStandsOnItsOwn() {
        ChatLog log = new ChatLog();
        log.add(ChatLog.Kind.RESULT, "computer_release_control: Done");
        ChatItems.Item activity = ChatItems.of(log.entries()).get(0);
        assertEquals("computer release control", activity.headline());
        assertEquals(ChatItems.Outcome.DONE, activity.outcome());
        assertFalse(activity.expandable());
    }

    @Test
    void aSwitchedOnFlagIsNamedAndOtherValuesAreCut() {
        assertEquals("computer take control \u00b7 helm, override automation",
                ChatItems.summary("computer_take_control", "{\"console\":\"helm\",\"override_automation\":true}"));
        String summary = ChatItems.summary("announce_shipwide",
                "{\"text\":\"All hands, brace for impact, this is a very long announcement\"}");
        assertTrue(summary.endsWith("\u2026"), summary);
        assertEquals("helm set throttle", ChatItems.summary("helm_set_throttle", "not json"));
    }
}
