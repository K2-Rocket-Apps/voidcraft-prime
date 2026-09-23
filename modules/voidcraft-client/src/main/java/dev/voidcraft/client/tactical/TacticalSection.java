package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleText;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * One titled block of the Tactical console: its lines, how many it could not carry, and why any of
 * its values are unknown.
 *
 * @param id which section
 * @param lines the lines, most important first
 * @param hidden rows the source reported beyond what it carried, drawn as an overflow count
 */
public record TacticalSection(Id id, List<Line> lines, int hidden) {

    public TacticalSection {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(lines, "lines");
        lines = List.copyOf(lines);
        if (hidden < 0) {
            throw new IllegalArgumentException("hidden must not be negative, got " + hidden);
        }
    }

    /**
     * Every distinct reason a value in this section is unknown, in first-seen order.
     *
     * @return the reasons, empty when every value is known
     */
    public List<UnknownReason> unknownReasons() {
        Set<UnknownReason> reasons = new LinkedHashSet<>();
        for (Line line : lines) {
            for (Cell cell : line.cells()) {
                if (cell.value() instanceof TacticalReading.Unknown unknown) {
                    reasons.add(unknown.reason());
                }
            }
        }
        return new ArrayList<>(reasons);
    }

    /**
     * Every cell in the section, in drawing order.
     *
     * @return the cells
     */
    public List<Cell> cells() {
        List<Cell> cells = new ArrayList<>();
        for (Line line : lines) {
            cells.addAll(line.cells());
        }
        return cells;
    }

    /**
     * The sections, in the order an operator decides: what am I shooting at, can I hit it, what can
     * I shoot with, what is protecting me, and what is going wrong.
     */
    public enum Id {
        /** The designated contact and what this seat knows of it. */
        TARGET,
        /** This seat's lock on that contact. */
        LOCK,
        /** What this seat has earned about the target's shields. */
        TARGET_SHIELDS,
        /** This hull's own energy weapons. */
        WEAPONS,
        /** This hull's own launchers and magazines. */
        ORDNANCE,
        /** This hull's own point-defense array. */
        POINT_DEFENSE,
        /** This hull's own shield regions. */
        OWN_SHIELDS,
        /** What this seat's own suite reports about being jammed. */
        EWAR,
        /** The Tactical-relevant slice of the ship's alerts. */
        ALERTS;

        /**
         * @return the lang key of the section's heading
         */
        public String titleKey() {
            return "voidcraft.tactical.section." + name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * One drawn line: one or more label/value cells side by side.
     *
     * @param cells the cells, at least one
     */
    public record Line(List<Cell> cells) {

        public Line {
            Objects.requireNonNull(cells, "cells");
            cells = List.copyOf(cells);
            if (cells.isEmpty()) {
                throw new IllegalArgumentException("a line carries at least one cell");
            }
        }

        /**
         * @param cells the cells
         * @return the line
         */
        public static Line of(Cell... cells) {
            return new Line(List.of(cells));
        }
    }

    /**
     * One label and the value beside it.
     *
     * @param label what the value is
     * @param value the value, known or not
     */
    public record Cell(ConsoleText label, TacticalReading value) {

        public Cell {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(value, "value");
        }

        /**
         * @param labelKey the label's lang key
         * @param value the value
         * @return the cell
         */
        public static Cell of(String labelKey, TacticalReading value) {
            return new Cell(ConsoleText.of(labelKey), value);
        }
    }
}
