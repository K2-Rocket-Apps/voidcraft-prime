package dev.voidcraft.client.lumen.chat;

import dev.voidcraft.model.json.JsonValue;
import java.util.Objects;
import java.util.Optional;

/**
 * One tool a model asked for.
 *
 * <p>{@code raw} is the call exactly as the provider sent it, and is what goes back to it in the conversation: Gemini
 * attaches a {@code thought_signature} to each call and refuses the next request with HTTP 400 if it is not echoed
 * (verified 2026-10-24), and another provider may attach something else tomorrow. Echoing the whole object keeps every
 * such field without the game having to know it.
 *
 * @param id the call's id, which its result answers
 * @param name the tool's name
 * @param arguments the arguments, as the model wrote them (one JSON object, not yet trusted)
 * @param raw the provider's own call object, echoed back verbatim; empty for a call the game made up (tests, console)
 */
public record ToolCall(String id, String name, String arguments, Optional<JsonValue.Obj> raw) {

    public ToolCall {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(arguments, "arguments");
        Objects.requireNonNull(raw, "raw");
    }
}
