package dev.voidcraft.application.computer;

import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;

/**
 * One thing the ship's computer can read or ask for (ADR-0136 D5): the extension point every later system adds to.
 *
 * <p>{@link LumenService} has already established, before {@link #invoke} runs, that the computer is operational, the
 * caller holds a seat when the tool needs one and a domain the descriptor names, and that the arguments satisfy the
 * descriptor's schema. A read tool answers only from what the caller's own seat is told. An action tool submits
 * exactly one registered command kind under the caller's own session and returns {@link ToolReply.Pending}; it never
 * calls a handler or a system directly.
 */
@CalledOn(ThreadRole.GAME)
public interface ComputerTool {

    /**
     * What a model is told about the tool.
     *
     * @return its descriptor
     */
    LumenToolDescriptor descriptor();

    /**
     * Runs one call.
     *
     * @param caller who is asking, resolved by the server
     * @param arguments arguments already checked against the descriptor's schema
     * @param tick the server tick
     * @return the answer, or the submitted command to wait on
     */
    ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick);
}
