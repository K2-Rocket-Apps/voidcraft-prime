package dev.voidcraft.client.lumen;

import dev.voidcraft.client.lumen.agent.Conversation;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One player's conversation kept between sessions (ADR-0136 D12), on their own machine: only the words, theirs and
 * Lumen's. Tool calls and answers are not kept: they describe a ship as it was, and a provider's own call fields mean
 * nothing to the next session's provider. Bounded to the last {@value #MAX_MESSAGES} messages.
 */
public final class HistoryStore {

    /** The most messages kept between sessions. */
    public static final int MAX_MESSAGES = 40;

    private static final JsonParser.Limits LIMITS = new JsonParser.Limits(262_144, 4, 4, MAX_MESSAGES + 8, 8_192, 16);

    private final Path file;

    /**
     * @param file where the history lives
     */
    public HistoryStore(Path file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    /**
     * Loads the kept words into a conversation; a missing or unreadable file adds nothing.
     *
     * @param into the conversation
     */
    public void load(Conversation into) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            JsonValue root = JsonParser.parse(Files.readString(file, StandardCharsets.UTF_8), LIMITS);
            if (!(root instanceof JsonValue.Arr array)) {
                return;
            }
            for (JsonValue entry : array.values()) {
                if (entry instanceof JsonValue.Obj obj) {
                    String text = obj.string("text").orElse("");
                    if (text.isBlank()) {
                        continue;
                    }
                    if (obj.string("role").filter("user"::equals).isPresent()) {
                        into.append(new ChatMessage.User(text));
                    } else if (obj.string("role").filter("assistant"::equals).isPresent()) {
                        into.append(new ChatMessage.Assistant(text, List.of()));
                    }
                }
            }
        } catch (IOException | JsonParser.JsonFormatException | RuntimeException unreadable) {
            // A history that cannot be read is a history not kept, never a game that will not start.
        }
    }

    /**
     * Saves the words of a conversation.
     *
     * @param from the conversation
     * @throws IOException when it cannot be written
     */
    public void save(Conversation from) throws IOException {
        List<JsonValue> kept = new ArrayList<>();
        for (ChatMessage message : from.messages()) {
            if (message instanceof ChatMessage.User user) {
                kept.add(JsonValue.object().put("role", "user").put("text", user.text()).build());
            } else if (message instanceof ChatMessage.Assistant assistant && assistant.toolCalls().isEmpty()
                    && !assistant.text().isBlank()) {
                kept.add(JsonValue.object().put("role", "assistant").put("text", assistant.text()).build());
            }
        }
        List<JsonValue> last = kept.size() > MAX_MESSAGES ? kept.subList(kept.size() - MAX_MESSAGES, kept.size())
                : kept;
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, JsonValue.array(last).toJson(), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException notAtomic) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Deletes the kept history.
     *
     * @throws IOException when it cannot be deleted
     */
    public void delete() throws IOException {
        Files.deleteIfExists(file);
    }
}
