package dev.voidcraft.client.lumen.agent;

import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenConsole;
import dev.voidcraft.contract.computer.LumenToolEntry;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * What the agent knows about the moment it is asked: the tools the server offers right now, which ship's computer it
 * is and who has each console, and how the speaker wants to be answered. Read again at every round, because a round
 * can change it: an order that takes a console makes that console's tools the computer's.
 *
 * @param catalog the server's latest catalog for the speaker, refreshed by the client as it changes
 * @param persona how Lumen speaks to this player
 * @param spoken whether the answer will be spoken aloud, which asks for shorter answers
 * @param offerUnavailable whether tools that cannot be used now are offered too, marked with why: a cloud model handles
 *     the whole list well; a small local model is offered only what it can use, which keeps its prompt short on a CPU
 */
public record Briefing(Supplier<Catalog> catalog, Persona persona, boolean spoken, boolean offerUnavailable) {

    /**
     * One catalog as the server sent it.
     *
     * @param view the computer's status, and which ship's computer it is
     * @param seatRole the speaker's own station role aboard, {@code namespace:path}, empty when they sit at none
     * @param tools every tool, available or not
     * @param consoles who has each console's controls, as the ship's computer sees them
     * @param version a number the client raises for every catalog it receives, so the agent can wait for a fresh one
     */
    public record Catalog(ComputerView view, String seatRole, List<LumenToolEntry> tools, List<LumenConsole> consoles,
            long version) {

        public Catalog {
            Objects.requireNonNull(view, "view");
            Objects.requireNonNull(seatRole, "seatRole");
            tools = List.copyOf(tools);
            consoles = List.copyOf(consoles);
        }

        /** An empty catalog, before the server has answered. */
        public static final Catalog NONE = new Catalog(ComputerView.NOT_ABOARD, "", List.of(), List.of(), 0L);
    }

    public Briefing {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(persona, "persona");
    }
}
