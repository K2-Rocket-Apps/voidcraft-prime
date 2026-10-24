package dev.voidcraft.client.lumen.agent;

import dev.voidcraft.client.lumen.chat.ProviderException;
import dev.voidcraft.model.computer.LumenToolStatus;
import java.util.Objects;

/**
 * What the agent tells the screen as a turn runs (ADR-0136 D8): the chat shows each tool as it is asked and answered,
 * so the player sees what the computer did, in order, and why it stopped.
 */
public sealed interface AgentEvent permits AgentEvent.Thinking, AgentEvent.ToolRequested, AgentEvent.ToolAnswered,
        AgentEvent.Replied, AgentEvent.Retrying, AgentEvent.Failed, AgentEvent.Finished {

    /**
     * Waiting on the model.
     *
     * @param round which round of the turn, from 1
     */
    record Thinking(int round) implements AgentEvent {
    }

    /**
     * A tool was asked for and is being sent.
     *
     * @param callId the call
     * @param tool its name
     * @param arguments its arguments as the model wrote them
     */
    record ToolRequested(String callId, String tool, String arguments) implements AgentEvent {

        public ToolRequested {
            Objects.requireNonNull(callId, "callId");
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(arguments, "arguments");
        }
    }

    /**
     * A tool answered.
     *
     * @param callId the call
     * @param tool its name
     * @param status how
     * @param body its answer, one JSON object as text
     */
    record ToolAnswered(String callId, String tool, LumenToolStatus status, String body) implements AgentEvent {

        public ToolAnswered {
            Objects.requireNonNull(callId, "callId");
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(body, "body");
        }
    }

    /**
     * The model's words to the speaker.
     *
     * @param text what it said
     */
    record Replied(String text) implements AgentEvent {

        public Replied {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * The model was busy or rate limited, and is asked again after a short wait.
     *
     * @param kind why it could not answer
     * @param waitMillis how long until it is asked again
     * @param message the provider's short description, holding no secret
     */
    record Retrying(ProviderException.Kind kind, long waitMillis, String message) implements AgentEvent {

        public Retrying {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * The model could not be asked.
     *
     * @param kind why, in terms the player can act on
     * @param message a short description, holding no secret
     */
    record Failed(ProviderException.Kind kind, String message) implements AgentEvent {

        public Failed {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * The turn is over.
     *
     * @param end how it ended
     * @param rounds how many model rounds it took
     * @param toolCalls how many tools it called
     */
    record Finished(End end, int rounds, int toolCalls) implements AgentEvent {

        public Finished {
            Objects.requireNonNull(end, "end");
        }
    }

    /** How a turn ended. */
    enum End {
        /** The model answered. */
        ANSWERED,
        /** The player cancelled. */
        CANCELLED,
        /** The model could not be asked. */
        FAILED,
        /** It used every round it may. */
        ROUND_LIMIT,
        /** It ran out of time. */
        TIME_LIMIT,
        /** It asked for more tools than one turn may call. */
        TOOL_LIMIT
    }
}
