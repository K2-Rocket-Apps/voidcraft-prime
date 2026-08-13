package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentEvent;

/**
 * Receives authoritative component mutations as they commit.
 *
 * <p>Listeners run on the game thread, synchronously, in registration order. A listener that
 * throws rolls back the live set for that mutation and fails the caller; there is no swallowed
 * side channel. A key minted by a register that then rolled back is not reused.
 */
@FunctionalInterface
public interface ComponentListener {

    /**
     * A register, update, or remove has committed.
     *
     * @param event the event
     */
    void onComponentEvent(ComponentEvent event);
}
