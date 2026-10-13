package dev.voidcraft.domain.match;

import java.util.Objects;

/**
 * One side of a match (ADR-0120 D5), by name. A side is server state the match runtime assigns; no client input ever
 * names one.
 *
 * @param name the side's name, such as {@code A}
 */
public record SideId(String name) {

    public SideId {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("a side has a name");
        }
    }

    @Override
    public String toString() {
        return name;
    }
}
