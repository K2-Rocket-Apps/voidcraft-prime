package dev.voidcraft.client.lumen.agent;

import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenToolEntry;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * What the agent knows about the moment it is asked: the tools the server offers the speaker's seat right now, the
 * seat, the computer's state, and how the speaker wants to be answered. Read again at every round, because a round can
 * change it: taking a console's controls makes its tools available to the next round.
 *
 * @param catalog the server's latest catalog for the speaker, refreshed by the client as it changes
 * @param persona how Lumen speaks to this player
 * @param spoken whether the answer will be spoken aloud, which asks for shorter answers
 * @param offerUnavailable whether tools the seat cannot use now are offered too, marked with why: a cloud model handles
 *     the whole list well and can then act on a console the moment it takes it; a small local model is offered only
 *     what it can use, which keeps its prompt short on a CPU
 */
public record Briefing(Supplier<Catalog> catalog, Persona persona, boolean spoken, boolean offerUnavailable) {

    /**
     * One catalog as the server sent it.
     *
     * @param view the computer's status
     * @param seatRole the speaker's station role, {@code namespace:path}, empty when not seated
     * @param tools every tool, available or not
     * @param linked whether the speaker holds a shipboard computer link
     */
    public record Catalog(ComputerView view, String seatRole, List<LumenToolEntry> tools, boolean linked) {

        public Catalog {
            Objects.requireNonNull(view, "view");
            Objects.requireNonNull(seatRole, "seatRole");
            tools = List.copyOf(tools);
        }

        /** An empty catalog, before the server has answered. */
        public static final Catalog NONE = new Catalog(ComputerView.NOT_ABOARD, "", List.of(), false);
    }

    public Briefing {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(persona, "persona");
    }
}
