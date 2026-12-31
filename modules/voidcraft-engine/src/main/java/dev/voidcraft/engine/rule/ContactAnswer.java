package dev.voidcraft.engine.rule;

import java.util.Objects;

/**
 * The one answer for one contact. It is settled at first touch and kept until the contact ends, and it goes out with
 * every report of that contact, so that blocks, shields, shock and people follow the same answer.
 *
 * @param rule        for each body: whether its blocks break in this contact
 * @param firstShare  the share of the closing speed the pair's first body brought by herself
 * @param secondShare the share the second body, or the ground, brought
 */
public record ContactAnswer(PairRule rule, double firstShare, double secondShare) {

    public ContactAnswer {
        Objects.requireNonNull(rule, "rule");
    }
}
