package dev.voidcraft.domain.transporter;

import java.util.UUID;

/**
 * Whether a paired crew member carries their communicator, and whether its cell holds a charge (plan section 5.10): a
 * beam-up or extraction locks on the communicator's own signal, so an empty cell, or a communicator left behind,
 * cannot be beamed by. The server reads the holder's inventory; nothing a client says decides it.
 */
@FunctionalInterface
public interface CommunicatorCells {

    /** What the holder carries. */
    enum Cell {
        /** The communicator is on them, with charge. */
        CHARGED,
        /** It is on them, its cell empty. */
        EMPTY,
        /** It is not on them. */
        NOT_CARRIED
    }

    /** Every communicator carried and charged: for rigs with no inventories. */
    CommunicatorCells ALWAYS = (holder, communicator) -> Cell.CHARGED;

    /**
     * @param holder the paired crew member
     * @param communicator the communicator's id
     * @return what they carry
     */
    Cell cellOf(UUID holder, long communicator);
}
