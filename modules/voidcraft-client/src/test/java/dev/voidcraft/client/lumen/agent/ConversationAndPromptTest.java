package dev.voidcraft.client.lumen.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ToolCall;
import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.LumenToolKind;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The bounded conversation and the system prompt (ADR-0136 D8, D12). */
class ConversationAndPromptTest {

    @Test
    @DisplayName("old turns go whole, so the history never starts with an answer whose call was dropped")
    void trimsWholeTurns() {
        Conversation conversation = new Conversation();
        for (int turn = 0; turn < 40; turn++) {
            conversation.append(new ChatMessage.User("turn " + turn));
            conversation.append(new ChatMessage.Assistant("", List.of(new ToolCall("c" + turn, "helm_status", "{}",
                    Optional.empty()))));
            conversation.append(new ChatMessage.ToolResult("c" + turn, "helm_status", "{\"status\":\"OK\"}"));
            conversation.append(new ChatMessage.Assistant("answer " + turn, List.of()));
        }
        assertTrue(conversation.size() <= Conversation.MAX_MESSAGES);
        assertTrue(conversation.messages().get(0) instanceof ChatMessage.User user && user.text().startsWith("turn"));
        assertTrue(conversation.messages().get(conversation.size() - 1) instanceof ChatMessage.Assistant a
                && a.text().equals("answer 39"));
    }

    @Test
    @DisplayName("an unfinished turn's calls and answers are dropped before the next turn")
    void closesUnfinishedTurns() {
        Conversation conversation = new Conversation();
        conversation.append(new ChatMessage.User("one"));
        conversation.append(new ChatMessage.Assistant("done", List.of()));
        conversation.append(new ChatMessage.User("two"));
        conversation.append(new ChatMessage.Assistant("", List.of(new ToolCall("a", "x", "{}", Optional.empty()))));
        conversation.append(new ChatMessage.ToolResult("a", "x", "{}"));
        conversation.closeUnfinishedTurn();
        assertEquals(3, conversation.size());
        assertTrue(conversation.messages().get(2) instanceof ChatMessage.User user && user.text().equals("two"));
    }

    @Test
    @DisplayName("the prompt names the seat, the computer, the persona and what is unavailable, and asks for speech")
    void prompt() {
        Briefing.Catalog catalog = new Briefing.Catalog(new ComputerView(true, ComputerAvailability.OPERATIONAL, 2,
                2, 1, 900), "voidcraft:computer", List.of(
                        new LumenToolEntry("helm_status", "Reads the Helm.", LumenToolKind.READ, true, "", "{}"),
                        new LumenToolEntry("weapons_fire", "Fires.", LumenToolKind.ACTION, false,
                                "needs WEAPONS: held at Tactical", "{}")), true);
        Persona persona = new Persona("Aria", Persona.Tone.TERSE, "Captain", "use metric\u0007 units");
        String text = SystemPrompt.write(new Briefing(() -> catalog, persona, true, true));
        assertTrue(text.startsWith("You are Aria"));
        assertTrue(text.contains("address as \"Captain\""));
        assertTrue(text.contains("computer (by shipboard computer link"));
        assertTrue(text.contains("operational, 2 of 2 cores in service, 1 powered"));
        assertTrue(text.contains("- weapons_fire: needs WEAPONS: held at Tactical"));
        assertTrue(text.contains("spoken aloud"));
        assertTrue(text.contains("use metric  units"), "control characters are stripped from the player's notes");
        assertTrue(text.contains("override_automation only when the speaker has confirmed"));
        assertTrue(text.contains("FREE, take it at once without asking"), "a live run asked before taking a console");
        assertTrue(text.contains("systems_overview reads shields"), "a live run said it could not see the shields");
        assertFalse(text.contains("\u0007"));
    }
}
