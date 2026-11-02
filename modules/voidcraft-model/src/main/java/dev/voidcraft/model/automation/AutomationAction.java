package dev.voidcraft.model.automation;

import dev.voidcraft.model.space.BlockCell;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * THEN: one action and its arguments.
 *
 * @param kind what is done
 * @param first its first argument, in the range {@link AutomationActionKind#first()} admits
 * @param second its second argument, in the range {@link AutomationActionKind#second()} admits
 * @param cell the ship-local cell of the breaker, door or airlock it acts on: present exactly when
 *     {@link AutomationActionKind#needsCell()}
 */
public record AutomationAction(AutomationActionKind kind, int first, int second, Optional<BlockCell> cell) {

    public AutomationAction {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(cell, "cell");
        if (!kind.first().admits(first) || !kind.second().admits(second)) {
            throw new IllegalArgumentException("action " + kind + " does not admit " + first + ", " + second);
        }
        if (cell.isPresent() != kind.needsCell()) {
            throw new IllegalArgumentException("action " + kind + (kind.needsCell() ? " needs" : " takes no")
                    + " cell");
        }
    }

    /**
     * An action that names no cell.
     *
     * @param kind what is done
     * @param first its first argument
     * @param second its second argument
     * @return the action
     */
    public static AutomationAction of(AutomationActionKind kind, int first, int second) {
        return new AutomationAction(kind, first, second, Optional.empty());
    }

    /** @return the action in words */
    public String describe() {
        return kind.describe(first, second, cell.map(AutomationAction::cellWords).orElse(""));
    }

    /**
     * @param cell a ship-local cell
     * @return how the console writes it
     */
    public static String cellWords(BlockCell cell) {
        return String.format(Locale.ROOT, "%d %d %d", cell.x(), cell.y(), cell.z());
    }
}
