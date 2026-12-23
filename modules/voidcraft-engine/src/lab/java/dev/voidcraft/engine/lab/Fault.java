package dev.voidcraft.engine.lab;

import java.util.Objects;

/** One thing the judge refuses in a run, with the step it was first seen in and the numbers. */
public record Fault(Kind kind, long step, String text) {

    /** What the judge looks for. */
    public enum Kind {
        /** A number is not a number, or is without end. */
        NOT_A_NUMBER,
        /** What the engine says of a body does not fit the cells that are left of it. */
        CELLS_AND_WEIGHT,
        /** Two blocks that are both still there were in the same place: one ship went through the other. */
        WENT_THROUGH,
        /** Blocks overlap by more than a quarter of a block beyond what is visibly crushed. */
        OVERLAP,
        /** They came apart faster than a twentieth of the speed they met at. */
        BOUNCED,
        /** Most of the damage came after they had stopped closing. */
        BROKE_TOO_LATE,
        /** Too much of the damage slowed nobody. */
        UNPAID_DAMAGE,
        /** Energy came from nowhere or went nowhere. */
        ENERGY,
        /** Momentum came from nowhere or went nowhere. */
        MOMENTUM,
        /** Naming the ships in the other order changed the result. */
        ORDER
    }

    public Fault {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(text, "text");
    }

    @Override
    public String toString() {
        return kind + " in step " + step + ": " + text;
    }
}
