package dev.voidcraft.contract.automation;

import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationRuleState;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;

/**
 * What one seat at an Automation Console is shown (ADR-0147 D2, D8): the ship's own automation, decided on the server
 * and projected to that seat alone. It names no other ship and no contact, so nothing in it is sensor knowledge.
 *
 * @param revision the rule set's revision, which every list edit names back
 * @param tick the simulation tick it was taken at, so "last fired" can be shown as an age
 * @param suspended whether a Fleet Battle holds the ship
 * @param switches each switchable automation and whether it is on
 * @param systems one card per existing automation
 * @param rules every crew-made rule, in order, with where it stands
 * @param journal the newest firings and refusals, newest last
 * @param cells the breakers, doors and airlocks a rule may name, for the editor's picker
 */
public record AutomationConsoleView(
        long revision,
        long tick,
        boolean suspended,
        List<SwitchRow> switches,
        List<SystemRow> systems,
        List<RuleRow> rules,
        List<String> journal,
        List<CellRow> cells) {

    /** The longest reason or journal line a projection carries. */
    public static final int MAX_LINE = 120;
    /** The most system cards. */
    public static final int MAX_SYSTEMS = 12;
    /** The most journal lines. */
    public static final int MAX_JOURNAL = 16;
    /** The most picker cells. */
    public static final int MAX_CELLS = 72;

    public AutomationConsoleView {
        switches = List.copyOf(Objects.requireNonNull(switches, "switches"));
        systems = List.copyOf(Objects.requireNonNull(systems, "systems"));
        rules = List.copyOf(Objects.requireNonNull(rules, "rules"));
        journal = List.copyOf(Objects.requireNonNull(journal, "journal"));
        cells = List.copyOf(Objects.requireNonNull(cells, "cells"));
        if (systems.size() > MAX_SYSTEMS || journal.size() > MAX_JOURNAL || cells.size() > MAX_CELLS) {
            throw new IllegalArgumentException("automation console view over its bounds");
        }
    }

    /** An empty view: what a console shows before the first projection arrives. */
    public static final AutomationConsoleView EMPTY = new AutomationConsoleView(-1L, 0L, false, List.of(), List.of(),
            List.of(), List.of(), List.of());

    /**
     * One switch.
     *
     * @param which the switch
     * @param on whether it is on
     */
    public record SwitchRow(AutomationSwitch which, boolean on) {
        public SwitchRow {
            Objects.requireNonNull(which, "which");
        }
    }

    /** How a system card is lit. */
    public enum Lamp {
        /** Running or answering. */
        ACTIVE,
        /** Ready, idle. */
        STANDBY,
        /** Switched off or not fitted. */
        OFF,
        /** Prevented: a Fleet Battle, a missing console, a fault. */
        BLOCKED
    }

    /**
     * One existing automation's card.
     *
     * @param name what it is called
     * @param lamp how it is lit
     * @param state its state in one or two words
     * @param detail what it is doing or why it stopped
     */
    public record SystemRow(String name, Lamp lamp, String state, String detail) {
        public SystemRow {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(lamp, "lamp");
            state = clip(state);
            detail = clip(detail);
        }
    }

    /**
     * One crew-made rule and where it stands.
     *
     * @param rule the rule
     * @param state where it stands
     * @param reason why, in words
     * @param lastFiredTick when it last fired, or {@code Long.MIN_VALUE}
     * @param firings how often it fired this run
     */
    public record RuleRow(AutomationRule rule, AutomationRuleState state, String reason, long lastFiredTick,
            int firings) {
        public RuleRow {
            Objects.requireNonNull(rule, "rule");
            Objects.requireNonNull(state, "state");
            reason = clip(reason);
        }
    }

    /**
     * A breaker, door or airlock a rule may name.
     *
     * @param kind which of the three
     * @param cell its ship-local cell
     */
    public record CellRow(AutomationActionKind kind, BlockCell cell) {
        public CellRow {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(cell, "cell");
        }
    }

    /**
     * @param text some text
     * @return it, cut to {@link #MAX_LINE} printable characters
     */
    public static String clip(String text) {
        Objects.requireNonNull(text, "text");
        StringBuilder clean = new StringBuilder(Math.min(text.length(), MAX_LINE));
        for (int index = 0; index < text.length() && clean.length() < MAX_LINE; index++) {
            char c = text.charAt(index);
            clean.append(c >= 0x20 && c <= 0x7e ? c : '?');
        }
        return clean.toString();
    }
}
