package dev.voidcraft.client.lumen.agent;

import dev.voidcraft.model.computer.LumenToolStatus;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * How the agent calls a ship computer tool: one {@code LumenRequest.Call} to the server, answered by its
 * {@code LumenReply.Result}. The server decides everything; this only carries the request and the answer.
 */
@FunctionalInterface
public interface ToolGateway {

    /**
     * A tool's answer.
     *
     * @param status how the server answered
     * @param body its answer, one JSON object as text
     */
    record Outcome(LumenToolStatus status, String body) {

        public Outcome {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(body, "body");
        }
    }

    /**
     * Calls one tool.
     *
     * @param tool its name
     * @param arguments its arguments, one JSON object as text
     * @return the server's answer when it arrives
     */
    CompletableFuture<Outcome> call(String tool, String arguments);
}
