package dev.voidcraft.client.lumen.agent;

import dev.voidcraft.client.lumen.chat.ChatMessage;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One player's conversation with Lumen (ADR-0136 D12), kept on their own machine: every turn's words, tool calls and
 * tool answers, without the system prompt, which is written fresh each turn from the current state.
 *
 * <p>Bounded by whole turns: when it grows past {@link #MAX_MESSAGES} messages or {@link #MAX_CHARS} characters the
 * oldest turns go, a turn at a time, so it never starts with a tool answer whose call was dropped (every provider
 * refuses that). Thread-safe; the agent appends from its own thread while the screen reads.
 */
public final class Conversation {

    /** The most messages kept. */
    public static final int MAX_MESSAGES = 80;

    /** The most characters kept. */
    public static final int MAX_CHARS = 48_000;

    private final List<ChatMessage> messages = new ArrayList<>();

    /**
     * Appends one message, then trims old turns.
     *
     * @param message the message
     */
    public synchronized void append(ChatMessage message) {
        messages.add(Objects.requireNonNull(message, "message"));
        trim();
    }

    /** @return the messages, oldest first */
    public synchronized List<ChatMessage> messages() {
        return List.copyOf(messages);
    }

    /** Forgets everything. */
    public synchronized void clear() {
        messages.clear();
    }

    /** @return how many messages are kept */
    public synchronized int size() {
        return messages.size();
    }

    /**
     * Drops whatever the last unfinished turn left behind: a cancelled or failed turn can end with tool calls nobody
     * answered, which the next request must not carry.
     */
    public synchronized void closeUnfinishedTurn() {
        while (!messages.isEmpty()) {
            ChatMessage last = messages.get(messages.size() - 1);
            if (last instanceof ChatMessage.Assistant assistant && !assistant.toolCalls().isEmpty()) {
                messages.remove(messages.size() - 1);
                continue;
            }
            if (last instanceof ChatMessage.ToolResult) {
                // Keep answered calls only if their assistant message is still followed by a closing answer; an
                // unfinished turn's results go with it.
                int start = messages.size() - 1;
                while (start > 0 && messages.get(start - 1) instanceof ChatMessage.ToolResult) {
                    start--;
                }
                messages.subList(start, messages.size()).clear();
                continue;
            }
            break;
        }
    }

    private void trim() {
        while (messages.size() > MAX_MESSAGES || chars() > MAX_CHARS) {
            int next = 1;
            while (next < messages.size() && !(messages.get(next) instanceof ChatMessage.User)) {
                next++;
            }
            if (next >= messages.size()) {
                // One turn larger than the whole bound: keep only its last message rather than nothing.
                ChatMessage last = messages.get(messages.size() - 1);
                messages.clear();
                if (!(last instanceof ChatMessage.ToolResult)) {
                    messages.add(last);
                }
                return;
            }
            messages.subList(0, next).clear();
        }
    }

    private int chars() {
        int total = 0;
        for (ChatMessage message : messages) {
            if (message instanceof ChatMessage.User user) {
                total += user.text().length();
            } else if (message instanceof ChatMessage.Assistant assistant) {
                total += assistant.text().length();
                for (var call : assistant.toolCalls()) {
                    total += call.arguments().length() + call.name().length();
                }
            } else if (message instanceof ChatMessage.ToolResult result) {
                total += result.content().length();
            } else if (message instanceof ChatMessage.System system) {
                total += system.text().length();
            }
        }
        return total;
    }
}
