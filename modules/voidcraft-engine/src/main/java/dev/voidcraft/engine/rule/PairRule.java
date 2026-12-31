package dev.voidcraft.engine.rule;

import java.util.Objects;

/**
 * What holds between two bodies. It wins over what holds for each of them.
 *
 * @param first           for the blocks of the pair's first body
 * @param second          for the blocks of the pair's second body
 * @param noShieldContact true while one launches from, comes back to or docks with the other: shields let them pass
 */
public record PairRule(BreakRule first, BreakRule second, boolean noShieldContact) {

    public PairRule {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
    }
}
