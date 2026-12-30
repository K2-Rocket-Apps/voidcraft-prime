package dev.voidcraft.domain.automation;

import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationRuleSet;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Every ship's automation rules and switches, owned by the server (ADR-0147).
 *
 * <p>Written only by {@code AutomationEditHandler}, after the station pipeline admitted a seat at the ship's
 * Automation Console, and by persistence when a ship's saved set comes back. Read by the rule engine, by RETURN FIRE
 * and the course keeper for their switches, and by the console's projection. A ship nobody has touched has no entry
 * and reads {@link AutomationRuleSet#EMPTY}: every switch on, no rules. A retired ship is forgotten and listed for
 * persistence to delete her file.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipAutomationBook implements ShipLifecycleListener {

    /** The most RUN presses waiting for the engine, over every ship. */
    public static final int MAX_PENDING_RUNS = 64;

    private final Map<ShipKey, AutomationRuleSet> sets = new HashMap<>();
    private final Set<ShipKey> dirty = new LinkedHashSet<>();
    private final Set<ShipKey> retired = new LinkedHashSet<>();
    private final List<ManualRun> runs = new ArrayList<>();
    private final Map<ShipKey, String> lastEdit = new HashMap<>();

    /**
     * A crew member's RUN press, or a one-off action from the console's Systems page, waiting for the engine's next
     * tick.
     *
     * @param ship the ship
     * @param ruleId the rule, or 0 for a one-off action
     * @param action the one-off action, present exactly when {@code ruleId} is 0
     * @param by who pressed it
     * @param tick when
     */
    public record ManualRun(ShipKey ship, int ruleId,
            java.util.Optional<dev.voidcraft.model.automation.AutomationAction> action, ActorKey by, long tick) {
        public ManualRun {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(by, "by");
            if ((ruleId == 0) != action.isPresent()) {
                throw new IllegalArgumentException("a one-off action has rule 0; a rule's run names no action");
            }
        }
    }

    /**
     * @param ship a ship
     * @return her rules and switches
     */
    public AutomationRuleSet of(ShipKey ship) {
        return sets.getOrDefault(Objects.requireNonNull(ship, "ship"), AutomationRuleSet.EMPTY);
    }

    /**
     * @param ship a ship
     * @param which a switch
     * @return whether that switch is on for her; its own default for a ship nobody has touched
     */
    public boolean on(ShipKey ship, AutomationSwitch which) {
        Objects.requireNonNull(which, "which");
        AutomationRuleSet set = sets.get(Objects.requireNonNull(ship, "ship"));
        return set == null ? which.defaultOn() : set.switches().on(which);
    }

    /** @return every ship whose automation was ever set in this run, or read from a file */
    public Set<ShipKey> ships() {
        return Set.copyOf(sets.keySet());
    }

    /**
     * Applies one admitted edit.
     *
     * @param ship the ship whose console the edit came from
     * @param edit the edit
     * @param by who made it
     * @param tick when
     * @return the refusal, empty when it was applied
     */
    public Optional<StationFaultCode> apply(ShipKey ship, AutomationEdit edit, ActorKey by, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(edit, "edit");
        Objects.requireNonNull(by, "by");
        AutomationRuleSet current = of(ship);
        Optional<AutomationRuleSet> next;
        String what;
        if (edit instanceof AutomationEdit.SaveRule save) {
            if (save.expectedRevision() != current.revision()) {
                return Optional.of(StationFaultCode.SUPERSEDED);
            }
            if (save.rule().id() == 0 && current.rules().size() >= dev.voidcraft.model.automation.AutomationLimits
                    .MAX_RULES) {
                return Optional.of(StationFaultCode.INSUFFICIENT_RESOURCE);
            }
            next = current.save(save.rule());
            what = save.rule().id() == 0 ? "added a rule" : "saved rule " + save.rule().id();
        } else if (edit instanceof AutomationEdit.DeleteRule delete) {
            if (delete.expectedRevision() != current.revision()) {
                return Optional.of(StationFaultCode.SUPERSEDED);
            }
            next = current.delete(delete.id());
            what = "deleted rule " + delete.id();
        } else if (edit instanceof AutomationEdit.MoveRule move) {
            if (move.expectedRevision() != current.revision()) {
                return Optional.of(StationFaultCode.SUPERSEDED);
            }
            next = current.move(move.id(), move.delta());
            what = "moved rule " + move.id();
        } else if (edit instanceof AutomationEdit.EnableRule enable) {
            next = current.enable(enable.id(), enable.enabled());
            what = (enable.enabled() ? "enabled" : "disabled") + " rule " + enable.id();
        } else if (edit instanceof AutomationEdit.SetSwitch set) {
            next = Optional.of(current.withSwitch(set.which(), set.on()));
            what = "turned " + set.which().label().toLowerCase(Locale.ROOT) + (set.on() ? " on" : " off");
        } else if (edit instanceof AutomationEdit.RunRule run) {
            if (current.rule(run.id()).isEmpty()) {
                return Optional.of(StationFaultCode.TARGET_UNAVAILABLE);
            }
            if (runs.size() >= MAX_PENDING_RUNS) {
                return Optional.of(StationFaultCode.RATE_LIMITED);
            }
            runs.add(new ManualRun(ship, run.id(), Optional.empty(), by, tick));
            return Optional.empty();
        } else if (edit instanceof AutomationEdit.RunAction action) {
            if (runs.size() >= MAX_PENDING_RUNS) {
                return Optional.of(StationFaultCode.RATE_LIMITED);
            }
            runs.add(new ManualRun(ship, 0, Optional.of(action.action()), by, tick));
            return Optional.empty();
        } else {
            return Optional.of(StationFaultCode.MALFORMED);
        }
        if (next.isEmpty()) {
            return Optional.of(StationFaultCode.TARGET_UNAVAILABLE);
        }
        put(ship, next.orElseThrow());
        lastEdit.put(ship, String.format(Locale.ROOT, "actor %d %s at tick %d", by.value(), what, tick));
        return Optional.empty();
    }

    /**
     * Restores a ship's saved set, as persistence reads it at boot. Not marked dirty: it is what the file holds.
     *
     * @param ship the ship
     * @param set her saved set
     */
    public void install(ShipKey ship, AutomationRuleSet set) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(set, "set");
        if (set.isEmpty()) {
            sets.remove(ship);
        } else {
            sets.put(ship, set);
        }
        retired.remove(ship);
    }

    /**
     * Takes every RUN press waiting since the last call.
     *
     * @return the presses, oldest first
     */
    public List<ManualRun> takeRuns() {
        if (runs.isEmpty()) {
            return List.of();
        }
        List<ManualRun> taken = List.copyOf(runs);
        runs.clear();
        return taken;
    }

    /**
     * @param ship a ship
     * @return who last changed her automation, and how, for {@code inspect automation}
     */
    public Optional<String> lastEdit(ShipKey ship) {
        return Optional.ofNullable(lastEdit.get(Objects.requireNonNull(ship, "ship")));
    }

    /** @return the ships changed since the last {@link #acknowledge} */
    public Set<ShipKey> dirtyShips() {
        return Set.copyOf(dirty);
    }

    /**
     * Marks ships saved.
     *
     * @param saved the ships whose current set was written
     */
    public void acknowledge(Set<ShipKey> saved) {
        dirty.removeAll(saved);
    }

    /** @return the ships retired since the last {@link #acknowledgeRetired}, whose files are to be deleted */
    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retired);
    }

    /**
     * Marks retired ships' files deleted.
     *
     * @param deleted the ships
     */
    public void acknowledgeRetired(Set<ShipKey> deleted) {
        retired.removeAll(deleted);
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.to() == ShipLifecycleState.RETIRED) {
            ShipKey ship = transition.after().ship();
            sets.remove(ship);
            dirty.remove(ship);
            lastEdit.remove(ship);
            runs.removeIf(run -> run.ship().equals(ship));
            retired.add(ship);
        }
    }

    /**
     * Keeps the set even when it is back to every switch on and no rules: its revision must only ever rise in a run,
     * or an edit made against a console's older view could pass the stale-revision check (a live smoke run found the
     * revision falling back to 0). Persistence still deletes such a ship's file.
     */
    private void put(ShipKey ship, AutomationRuleSet set) {
        sets.put(ship, set);
        dirty.add(ship);
    }
}
