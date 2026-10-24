package dev.voidcraft.model.computer;

import dev.voidcraft.model.json.JsonValue;
import java.util.Objects;

/**
 * The server's answer to one tool call (ADR-0136 D5).
 *
 * @param status how it was answered
 * @param body the answer: data for a read, the outcome for an action, the reason for a refusal
 */
public record LumenToolResult(LumenToolStatus status, JsonValue.Obj body) {

    /** The largest body the server sends, in characters of compact JSON. */
    public static final int MAX_BODY_CHARS = 16_384;

    public LumenToolResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(body, "body");
    }

    /**
     * An answer with only an explanation.
     *
     * @param status how it was answered
     * @param explanation a plain sentence a model can relay
     * @return the result
     */
    public static LumenToolResult of(LumenToolStatus status, String explanation) {
        return new LumenToolResult(status, JsonValue.object().put("explanation", explanation).build());
    }

    /**
     * A read tool's data.
     *
     * @param body the data
     * @return an {@link LumenToolStatus#OK} result
     */
    public static LumenToolResult ok(JsonValue.Obj body) {
        return new LumenToolResult(LumenToolStatus.OK, body);
    }
}
