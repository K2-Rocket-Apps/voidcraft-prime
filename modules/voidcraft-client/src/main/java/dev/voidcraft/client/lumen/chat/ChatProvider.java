package dev.voidcraft.client.lumen.chat;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.model.json.JsonValue;
import java.util.List;
import java.util.Objects;

/**
 * A model Lumen can talk to (ADR-0136 D10): a local {@code llama-server}, or a cloud provider the player consented to.
 * One blocking call per round of the agent loop, made on the agent's own thread, never on the game's.
 */
public interface ChatProvider {

    /**
     * A tool the model may call.
     *
     * @param name its name
     * @param description what it does, written for a model
     * @param parameters its arguments' JSON schema
     */
    record ToolSpec(String name, String description, JsonValue.Obj parameters) {

        public ToolSpec {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(parameters, "parameters");
        }
    }

    /**
     * One request.
     *
     * @param messages the conversation so far, system message first
     * @param tools the tools it may call now
     * @param maxTokens the longest answer
     * @param mustCallTool whether the answer must be a tool call (the agent asks this after an answer that said
     *     something was done when nothing was)
     */
    record Request(List<ChatMessage> messages, List<ToolSpec> tools, int maxTokens, boolean mustCallTool) {

        public Request {
            messages = List.copyOf(messages);
            tools = List.copyOf(tools);
            if (maxTokens <= 0) {
                throw new IllegalArgumentException("maxTokens must be positive");
            }
        }

        /**
         * A request the model may answer in words or with tool calls.
         *
         * @param messages the conversation so far, system message first
         * @param tools the tools it may call now
         * @param maxTokens the longest answer
         */
        public Request(List<ChatMessage> messages, List<ToolSpec> tools, int maxTokens) {
            this(messages, tools, maxTokens, false);
        }
    }

    /**
     * One answer.
     *
     * @param message what the model said and asked for
     * @param finishReason the provider's reason it stopped, as it named it
     * @param promptTokens tokens read, when the provider says
     * @param completionTokens tokens written, when the provider says
     */
    record Reply(ChatMessage.Assistant message, String finishReason, int promptTokens, int completionTokens) {

        public Reply {
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(finishReason, "finishReason");
        }
    }

    /**
     * Asks the model.
     *
     * @param request the request
     * @param cancel stops the request at once, closing its connection
     * @return the answer
     * @throws ProviderException with a kind the player can act on, and a message that holds no secret
     */
    Reply complete(Request request, CancelToken cancel) throws ProviderException;

    /** @return what the player is told they are talking to, such as "Gemini (gemini-3.5-flash)" */
    String describe();

    /** @return whether requests leave the player's machine, which needs their consent first */
    boolean cloud();
}
