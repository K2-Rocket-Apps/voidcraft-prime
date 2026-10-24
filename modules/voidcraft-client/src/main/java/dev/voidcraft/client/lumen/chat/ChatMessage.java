package dev.voidcraft.client.lumen.chat;

import java.util.List;
import java.util.Objects;

/**
 * One message of a conversation with a model, in the OpenAI chat shape every provider Lumen speaks to accepts
 * (ADR-0136 D10): Gemini's OpenAI-compatible endpoint, OpenRouter, and {@code llama-server}.
 */
public sealed interface ChatMessage permits ChatMessage.System, ChatMessage.User, ChatMessage.Assistant,
        ChatMessage.ToolResult {

    /**
     * Instructions for the model, written by the game.
     *
     * @param text the instructions
     */
    record System(String text) implements ChatMessage {

        public System {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * What the player said or typed.
     *
     * @param text their words
     */
    record User(String text) implements ChatMessage {

        public User {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * What the model answered: words, tool calls, or both. Its reasoning, when a provider sends it, is never kept: it
     * is not part of the conversation and must not be sent back (llama.cpp's {@code reasoning_content}).
     *
     * @param text its words, empty when it only called tools
     * @param toolCalls the tools it asked for, in order
     */
    record Assistant(String text, List<ToolCall> toolCalls) implements ChatMessage {

        public Assistant {
            Objects.requireNonNull(text, "text");
            toolCalls = List.copyOf(toolCalls);
        }
    }

    /**
     * A tool's answer, for the call it answers.
     *
     * @param callId the call's id
     * @param tool the tool's name
     * @param content the answer, one JSON object as text
     */
    record ToolResult(String callId, String tool, String content) implements ChatMessage {

        public ToolResult {
            Objects.requireNonNull(callId, "callId");
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(content, "content");
        }
    }
}
