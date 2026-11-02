package dev.voidcraft.application.automation;

import dev.voidcraft.application.computer.LumenExplanations;
import dev.voidcraft.application.station.LeaseYield;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.automation.ShipAutomationBook;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.station.ConsoleClaims;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.automation.AutomationAction;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationCondition;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationRuleSet;
import dev.voidcraft.model.automation.AutomationRuleState;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.AutomationLimits;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The ship's own crew-made automation rules (ADR-0146): WHEN a trigger, IF conditions, THEN actions, every action an
 * existing station command pressed from the ship's own console.
 *
 * <p><b>It is a crew without hands, like the others.</b> An action is sent from a server seat
 * ({@link StationAccessMode#SERVER}, which waives only the proximity a body-less seat cannot answer) at the ship's
 * lowest-numbered console of the role the action needs, under the ship's own automation actor, through
 * {@link StationGateway#submit}. Stages 5 to 10 and the subsystem's own handler decide it exactly as they decide a
 * crew member's press: power, readiness, arcs, interlocks, match crew and damage claims all still apply, and a refusal
 * is reported against the rule by name.
 *
 * <p><b>It never takes a console from anyone.</b> It seats itself only while no lease of anybody else's — a crew
 * member's, a crew actor's, ENGAGE ALL's, a kept course's, return fire's — stands at any console of that role, and no
 * claim holds the role; otherwise the action waits ({@link AutomationRuleState#WAITING}) and gives up after
 * {@value #SEAT_WAIT_TICKS} ticks. The one exception is a rule's DISENGAGE, which claims Tactical as the console's
 * Disengage key does, because standing ENGAGE ALL down is the whole of that action. Any crew member who takes a console
 * it sits at takes it at once ({@link LeaseYield}), and it closes each seat as soon as its commands are answered.
 *
 * <p><b>When.</b> Every {@value #EVALUATE_EVERY_TICKS} ticks, staggered by ship, for each ship with an enabled rule and
 * her custom rules switched on. A trigger is an edge between two consecutive snapshots of her own published state
 * ({@link AutomationReadings}); the first snapshot after a boot or an edit is a baseline and fires nothing. A rule that
 * fires waits out its cooldown, and one that fires {@value AutomationLimits#MAX_FIRINGS_PER_MINUTE} times in a minute
 * is stopped as a runaway until the crew switch it off and on.
 *
 * <p><b>Never in a Fleet Battle.</b> A ship a match owns has her rules {@link AutomationRuleState#SUSPENDED}: the
 * owner's rule is that automation the crew did not trigger stays out of a match.
 *
 * <p><b>Cost.</b> Per evaluated ship: one snapshot (O(1) views and her compartments) and O(rules × conditions)
 * comparisons, at most {@value AutomationLimits#MAX_RULES} × {@value AutomationLimits#MAX_CONDITIONS}. Per ship per
 * tick, at most {@value #MAX_SUBMITS_PER_TICK} submissions from one seat. At most {@value #MAX_SHIPS} ships run. No
 * component scan, no flood fill, nothing whole-ship.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipAutomationRules implements LeaseYield {

    /** How often each ship's rules are evaluated. */
    public static final int EVALUATE_EVERY_TICKS = 10;
    /** The most commands one ship's seat submits in a tick, under the bus's eight. */
    public static final int MAX_SUBMITS_PER_TICK = 4;
    /** The most commands one firing may queue for a ship. */
    public static final int MAX_QUEUED = 48;
    /** How long an action waits for an attended console before it gives up. */
    public static final int SEAT_WAIT_TICKS = 200;
    /** How long a seat waits for the drain's answers before it is closed. */
    public static final int ANSWER_TIMEOUT_TICKS = 40;
    /** How long a firing counts toward the runaway limit. */
    public static final int RUNAWAY_WINDOW_TICKS = 1200;
    /** How far back "hit recently" looks. */
    public static final int HIT_RECENTLY_TICKS = 200;
    /** The most ships whose rules run. */
    public static final int MAX_SHIPS = 256;
    /** The most journal lines kept per ship. */
    public static final int JOURNAL_LINES = 16;

    /** Its seats' session ids: clear of the computer's (2^25 below the top) and the crew's (2^23 below). */
    public static final long SESSION_BASE = Long.MAX_VALUE - (1L << 24);
    /** Its actors, one per ship, clear of every player's and every other automation's. */
    public static final long ACTOR_BASE = 9_000_000_000_000_000_000L;

    private final Ports ports;
    private final Map<ShipKey, ShipRun> ships = new LinkedHashMap<>();
    private final Map<SessionKey, Seat> seats = new HashMap<>();
    private long nextSlot;
    private int nextIncarnation = 1;

    /**
     * What it reads and acts through.
     *
     * @param gateway the station boundary every seat and command goes through
     * @param stations which consoles each ship has
     * @param directory which ships are active
     * @param book every ship's rules and switches
     * @param readings each ship's own published state
     * @param sides which ships a Fleet Battle holds
     * @param keeper the course keeper, handed a course a rule set at the Helm when the rule's seat stands up, exactly
     *     as a pilot's course is handed to it (ADR-0091); it keeps it only while the ship's course-keeper switch is on
     */
    public record Ports(
            StationGateway gateway,
            StationRegistry stations,
            ShipDirectory directory,
            ShipAutomationBook book,
            AutomationReadings readings,
            MatchSides sides,
            dev.voidcraft.application.station.CourseKeeping keeper) {

        public Ports {
            Objects.requireNonNull(keeper, "keeper");
            Objects.requireNonNull(gateway, "gateway");
            Objects.requireNonNull(stations, "stations");
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(book, "book");
            Objects.requireNonNull(readings, "readings");
            Objects.requireNonNull(sides, "sides");
        }
    }

    /**
     * One rule's standing, as the console shows it.
     *
     * @param id the rule
     * @param state where it stands
     * @param reason why, in words
     * @param lastFiredTick when it last fired, or {@code Long.MIN_VALUE}
     * @param firings how often it has fired this run
     */
    public record RuleStatus(int id, AutomationRuleState state, String reason, long lastFiredTick, int firings) {
    }

    /**
     * @param ports what it reads and acts through
     */
    public ShipAutomationRules(Ports ports) {
        this.ports = Objects.requireNonNull(ports, "ports");
    }

    /**
     * The actor a ship's rules act under.
     *
     * @param ship the ship
     * @return her automation actor
     */
    public static ActorKey actorOf(ShipKey ship) {
        return new ActorKey(ACTOR_BASE + Math.floorMod(ship.value(), 200_000_000_000_000_000L));
    }

    // -----------------------------------------------------------------
    // The tick
    // -----------------------------------------------------------------

    /**
     * One tick, in P3 after the station drain and after every other automation, before the crew: read what the drain
     * answered its seats, take RUN presses, evaluate the ships due, and press what is queued. What it submits drains
     * next tick.
     *
     * @param drained the drain's answers this tick
     * @param now the tick
     */
    public void tick(List<CommandAcknowledgement> drained, TickStamp now) {
        Objects.requireNonNull(drained, "drained");
        Objects.requireNonNull(now, "now");
        answer(drained, now);
        for (ShipAutomationBook.ManualRun run : ports.book().takeRuns()) {
            manual(run, now);
        }
        for (ShipKey ship : ports.book().ships()) {
            if (Math.floorMod(now.tick() + ship.value(), EVALUATE_EVERY_TICKS) == 0) {
                evaluate(ship, now);
            }
        }
        for (ShipRun run : List.copyOf(ships.values())) {
            boolean idle = run.outbox.isEmpty() && run.seat == null;
            if (idle && (!active(run.ship) || (!ports.book().ships().contains(run.ship) && run.journal.isEmpty()))) {
                // Kept while its ship is active and it has a journal to show, even with no rules: the console's
                // one-off actions are journalled here too.
                ships.remove(run.ship);
                continue;
            }
            press(run, now);
        }
    }

    private void evaluate(ShipKey ship, TickStamp now) {
        AutomationRuleSet set = ports.book().of(ship);
        ShipRun run = ships.get(ship);
        if (!active(ship)) {
            if (run != null) {
                abandon(run, now, "the ship is not active");
            }
            return;
        }
        if (run == null) {
            if (set.rules().stream().noneMatch(AutomationRule::enabled) || ships.size() >= MAX_SHIPS) {
                return;
            }
            run = new ShipRun(ship);
            ships.put(ship, run);
        }
        run.forget(set);
        if (ports.sides().owns(ship)) {
            abandon(run, now, "a Fleet Battle holds the ship");
            run.suspended = true;
            run.last = null;
            return;
        }
        run.suspended = false;
        if (!set.switches().on(AutomationSwitch.CUSTOM_RULES)) {
            abandon(run, now, "custom rules are switched off");
            run.last = null;
            return;
        }
        AutomationSnapshot snapshot = ports.readings().read(ship, now);
        AutomationSnapshot previous = run.last;
        for (AutomationRule rule : set.rules()) {
            RuleRun state = run.rule(rule.id());
            if (!rule.enabled()) {
                state.disable();
                continue;
            }
            if (!state.enabledSeen) {
                state.arm(now, conditionsHold(rule, snapshot, now), "watching: " + rule.trigger().describe());
                continue;
            }
            boolean holds = conditionsHold(rule, snapshot, now);
            boolean fired = previous != null && triggered(rule, previous, snapshot, state, holds, now);
            state.conditionsWere = holds;
            if (state.runaway) {
                continue;
            }
            if (fired && now.tick() >= state.cooldownUntil) {
                fire(run, rule, state, now, "fired: " + rule.trigger().describe());
            } else if (state.state == AutomationRuleState.ACTIVE && now.tick() >= state.cooldownUntil
                    && !run.queued(rule.id())) {
                state.set(AutomationRuleState.ARMED, "watching: " + rule.trigger().describe());
            }
        }
        run.last = snapshot;
    }

    /** The name a one-off action from the console's Systems page is journalled under. */
    public static final String CONSOLE = "Console";

    private void manual(ShipAutomationBook.ManualRun press, TickStamp now) {
        if (press.action().isPresent()) {
            oneOff(press, press.action().orElseThrow(), now);
            return;
        }
        AutomationRuleSet set = ports.book().of(press.ship());
        Optional<AutomationRule> rule = set.rule(press.ruleId());
        if (rule.isEmpty() || !active(press.ship())) {
            return;
        }
        ShipRun run = ships.computeIfAbsent(press.ship(), ShipRun::new);
        RuleRun state = run.rule(press.ruleId());
        if (ports.sides().owns(press.ship())) {
            state.set(AutomationRuleState.SUSPENDED, "not run: a Fleet Battle holds the ship");
            return;
        }
        if (!set.switches().on(AutomationSwitch.CUSTOM_RULES)) {
            state.set(AutomationRuleState.DISABLED, "not run: custom rules are switched off");
            return;
        }
        AutomationSnapshot snapshot = ports.readings().read(press.ship(), now);
        if (!conditionsHold(rule.orElseThrow(), snapshot, now)) {
            run.journal(now, rule.orElseThrow(), "RUN pressed, but its conditions do not hold");
            state.set(state.state, "RUN pressed at tick " + now.tick() + ": its conditions do not hold");
            return;
        }
        fire(run, rule.orElseThrow(), state, now, "RUN pressed by actor " + press.by().value());
    }

    /**
     * A one-off action from the console's Systems page: the crew member pressed it, so it is the crew's own act and is
     * carried out whatever the custom-rules switch says, except in a Fleet Battle, where the Automation Console sends
     * nothing at all (the crew act from the consoles themselves there).
     */
    private void oneOff(ShipAutomationBook.ManualRun press, AutomationAction action, TickStamp now) {
        if (!active(press.ship())) {
            return;
        }
        ShipRun run = ships.computeIfAbsent(press.ship(), ShipRun::new);
        if (ports.sides().owns(press.ship())) {
            run.journal(now, CONSOLE, action.describe() + " not sent: a Fleet Battle holds the ship");
            return;
        }
        AutomationRule carrier = new AutomationRule(0, CONSOLE, "", true,
                new dev.voidcraft.model.automation.AutomationTrigger(
                        dev.voidcraft.model.automation.AutomationTriggerKind.MANUAL, 0),
                true, List.of(), List.of(action), AutomationLimits.MIN_COOLDOWN_SECONDS);
        List<Pending> commands = new ArrayList<>();
        Optional<String> refused = expand(run.ship, carrier, action, commands, now);
        if (refused.isPresent()) {
            run.journal(now, CONSOLE, action.describe() + " not sent: " + refused.orElseThrow());
            return;
        }
        run.journal(now, CONSOLE, action.describe() + ": pressed by actor " + press.by().value());
        for (Pending command : commands) {
            if (run.outbox.size() < MAX_QUEUED) {
                run.outbox.addLast(command);
            }
        }
    }

    private void fire(ShipRun run, AutomationRule rule, RuleRun state, TickStamp now, String why) {
        state.firedAt.addLast(now.tick());
        while (!state.firedAt.isEmpty() && state.firedAt.peekFirst() <= now.tick() - RUNAWAY_WINDOW_TICKS) {
            state.firedAt.removeFirst();
        }
        if (state.firedAt.size() > AutomationLimits.MAX_FIRINGS_PER_MINUTE) {
            state.runaway = true;
            state.set(AutomationRuleState.BLOCKED, "stopped: it fired more than "
                    + AutomationLimits.MAX_FIRINGS_PER_MINUTE
                    + " times in a minute; edit it, or switch it off and on, to rearm");
            run.journal(now, rule, "stopped as a runaway");
            return;
        }
        state.lastFired = now.tick();
        state.firings++;
        state.cooldownUntil = now.tick() + 20L * rule.cooldownSeconds();
        state.set(AutomationRuleState.ACTIVE, why);
        run.journal(now, rule, why);
        for (int index = 0; index < rule.actions().size(); index++) {
            AutomationAction action = rule.actions().get(index);
            List<Pending> commands = new ArrayList<>();
            Optional<String> refused = expand(run.ship, rule, action, commands, now);
            if (refused.isPresent()) {
                state.set(AutomationRuleState.BLOCKED, action.describe() + ": " + refused.orElseThrow());
                run.journal(now, rule, action.describe() + " not sent: " + refused.orElseThrow());
                continue;
            }
            for (Pending command : commands) {
                if (run.outbox.size() >= MAX_QUEUED) {
                    state.set(AutomationRuleState.BLOCKED, "too many commands are already waiting on this ship");
                    return;
                }
                run.outbox.addLast(command);
            }
        }
    }

    // -----------------------------------------------------------------
    // Conditions and triggers
    // -----------------------------------------------------------------

    static boolean conditionsHold(AutomationRule rule, AutomationSnapshot snapshot, TickStamp now) {
        if (rule.conditions().isEmpty()) {
            return true;
        }
        for (AutomationCondition condition : rule.conditions()) {
            boolean holds = condition.comparison().test(reading(condition, snapshot, now), condition.value());
            if (rule.matchAll() && !holds) {
                return false;
            }
            if (!rule.matchAll() && holds) {
                return true;
            }
        }
        return rule.matchAll();
    }

    /** What the ship reads for one condition; a yes/no is 1 or 0, an alert kind is the kind when active. */
    static int reading(AutomationCondition condition, AutomationSnapshot snapshot, TickStamp now) {
        return switch (condition.kind()) {
            case LOWEST_SHIELD_PERCENT -> snapshot.lowestShieldPercent();
            case ANY_SHIELD_FACE_DOWN -> snapshot.collapsedFaces() > 0 ? 1 : 0;
            case SHIELDS_RAISED -> snapshot.shieldsRaised() ? 1 : 0;
            case SHIP_CONDITION -> snapshot.condition().ordinal();
            case ALERT_ACTIVE -> snapshot.alerts().containsKey(ShipAlertKind.values()[condition.value()])
                    ? condition.value() : -1;
            case COMBAT_STATUS -> snapshot.combat().ordinal();
            case AUTOPILOT_MODE -> snapshot.autopilot().ordinal();
            case ENGAGE_ALL_RUNNING -> snapshot.engageAll() ? 1 : 0;
            case RETURN_FIRE_ANSWERING -> snapshot.returnFire() ? 1 : 0;
            case ANY_COMPARTMENT_BREACHED -> snapshot.breached() ? 1 : 0;
            case LOWEST_PRESSURE_PERCENT -> snapshot.lowestPressurePercent();
            case LOWEST_OXYGEN_PERCENT -> snapshot.lowestOxygenPercent();
            case REACTOR_ALARM -> snapshot.reactorAlarm().ordinal();
            case THROTTLE_PERCENT -> snapshot.throttlePercent();
            case HIT_RECENTLY -> snapshot.lastHitTick() != Long.MIN_VALUE
                    && now.tick() - snapshot.lastHitTick() <= HIT_RECENTLY_TICKS ? 1 : 0;
        };
    }

    static boolean triggered(AutomationRule rule, AutomationSnapshot previous, AutomationSnapshot now,
            RuleRun state, boolean holds, TickStamp tick) {
        int argument = rule.trigger().argument();
        boolean edge = switch (rule.trigger().kind()) {
            case CONDITIONS_MET -> holds && !state.conditionsWere;
            case ALERT_RAISED -> {
                ShipAlertKind kind = ShipAlertKind.values()[argument];
                Long raised = now.alerts().get(kind);
                Long before = previous.alerts().get(kind);
                yield raised != null && (before == null || raised > before);
            }
            case CONDITION_AT_LEAST -> now.condition().ordinal() >= argument
                    && previous.condition().ordinal() < argument;
            case COMBAT_STATUS_BECOMES -> now.combat().ordinal() == argument
                    && previous.combat().ordinal() != argument;
            case SHIELD_FACE_COLLAPSED -> now.collapsedFaces() > previous.collapsedFaces();
            case SHIP_HIT -> now.lastHitTick() > previous.lastHitTick();
            case AUTOPILOT_RELEASED -> previous.autopilot() != AutopilotMode.OFF
                    && now.autopilot() == AutopilotMode.OFF;
            case ENGAGE_ALL_ENDED -> previous.engageAll() && !now.engageAll();
            case EVERY_SECONDS -> {
                if (tick.tick() - state.lastInterval >= 20L * argument) {
                    state.lastInterval = tick.tick();
                    yield true;
                }
                yield false;
            }
            case MANUAL -> false;
        };
        return edge && (rule.trigger().kind() == dev.voidcraft.model.automation.AutomationTriggerKind.CONDITIONS_MET
                || holds);
    }

    // -----------------------------------------------------------------
    // Actions into commands
    // -----------------------------------------------------------------

    /** Turns one action into the commands it presses; a refusal names what is missing. */
    private Optional<String> expand(ShipKey ship, AutomationRule rule, AutomationAction action, List<Pending> out,
            TickStamp now) {
        int a = action.first();
        int b = action.second();
        CommandTarget onShip = new CommandTarget.OnShip(ship);
        switch (action.kind()) {
            case THROTTLE -> add(out, rule, action, StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                    new CommandPayload.HelmThrottlePayload(a * 10, false), now);
            case ALL_STOP, EMERGENCY_STOP -> add(out, rule, action, StationCommandKinds.HELM_SET_INTENT,
                    CommandTarget.NONE, new CommandPayload.HelmIntentPayload(new HelmIntent(ModelVector.ZERO,
                            ModelVector.ZERO, Optional.empty(), Optional.empty(), 0.0, AssistFlags.HOVER,
                            action.kind() == AutomationActionKind.EMERGENCY_STOP)), now);
            case POWER_PIPS -> add(out, rule, action, StationCommandKinds.HELM_SET_POWER_DISTRIBUTION,
                    CommandTarget.NONE, a == 3 ? CommandPayload.PowerDistributionPayload.balance()
                            : new CommandPayload.PowerDistributionPayload(Optional.of(PowerFamily.values()[a]), b),
                    now);
            case AUTOPILOT -> add(out, rule, action, StationCommandKinds.NAV_SET_AUTOPILOT, CommandTarget.NONE,
                    new CommandPayload.AutopilotPayload(switch (a) {
                        case 1 -> AutopilotOrder.HOLD;
                        case 2 -> AutopilotOrder.CRUISE;
                        default -> AutopilotOrder.OFF;
                    }), now);
            case ENGAGE_ALL -> add(out, rule, action, StationCommandKinds.WEAPON_SET_ENGAGE_ALL, onShip,
                    new CommandPayload.EngageAllPayload(a != 0, a == 2 ? EngagementRules.WEAPONS_FREE
                            : EngagementRules.HOSTILE), now);
            case POINT_DEFENSE -> add(out, rule, action, StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL, onShip,
                    new CommandPayload.PointDefenseModeRequestPayload(PointDefenseMode.values()[a]), now);
            case SHIELDS -> add(out, rule, action, StationCommandKinds.SHIELD_SET_ENABLED, CommandTarget.NONE,
                    new CommandPayload.ShieldEnabledPayload(a == 1), now);
            case SHIELD_BOOST -> {
                for (ShieldRegion region : ShieldRegion.values()) {
                    if (a == ShieldRegion.values().length || region.ordinal() == a) {
                        add(out, rule, action, StationCommandKinds.SHIELD_SET_OVERCHARGE,
                                new CommandTarget.OnRegion(region),
                                new CommandPayload.ShieldOverchargePayload(b == 1 ? 1300 : 1000), now);
                    }
                }
            }
            case REACTOR -> {
                List<ComponentKey> reactors = ports.readings().reactors(ship);
                if (reactors.isEmpty() || a > reactors.size()) {
                    return Optional.of(reactors.isEmpty() ? "she has no reactor" : "she has no reactor " + a);
                }
                for (int index = 0; index < reactors.size(); index++) {
                    if (a != 0 && index != a - 1) {
                        continue;
                    }
                    CommandTarget target = new CommandTarget.OnComponent(reactors.get(index));
                    switch (b) {
                        case 0 -> add(out, rule, action, StationCommandKinds.REACTOR_SCRAM, target,
                                new CommandPayload.ReactorScramPayload(), now);
                        case 1 -> add(out, rule, action, StationCommandKinds.REACTOR_SHUTDOWN, target,
                                new CommandPayload.ReactorShutdownPayload(), now);
                        case 2 -> add(out, rule, action, StationCommandKinds.REACTOR_RESTART, target,
                                new CommandPayload.ReactorRestartPayload(), now);
                        case 3 -> add(out, rule, action, StationCommandKinds.REACTOR_FLUSH_COOLANT, target,
                                new CommandPayload.ReactorFlushCoolantPayload(), now);
                        default -> add(out, rule, action, StationCommandKinds.REACTOR_SET_TARGET, target,
                                new CommandPayload.ReactorSetTargetPayload(-1), now);
                    }
                }
            }
            case BREAKER, DOOR, AIRLOCK -> {
                Optional<ComponentKey> key = ports.readings().componentAt(ship, action.cell().orElseThrow(),
                        action.kind());
                if (key.isEmpty()) {
                    return Optional.of("there is no " + action.kind().name().toLowerCase(Locale.ROOT) + " at "
                            + AutomationAction.cellWords(action.cell().orElseThrow()) + " any more");
                }
                CommandTarget target = new CommandTarget.OnComponent(key.orElseThrow());
                if (action.kind() == AutomationActionKind.BREAKER) {
                    add(out, rule, action, StationCommandKinds.POWER_REQUEST_BREAKER, target,
                            new CommandPayload.BreakerPayload(a == 1), now);
                } else if (action.kind() == AutomationActionKind.DOOR) {
                    add(out, rule, action, StationCommandKinds.ATMOSPHERE_REQUEST_DOOR, target,
                            new CommandPayload.DoorControlPayload(DoorControlCommand.values()[a]), now);
                } else {
                    add(out, rule, action, StationCommandKinds.ATMOSPHERE_REQUEST_AIRLOCK, target,
                            new CommandPayload.AirlockCyclePayload(AirlockSide.values()[a]), now);
                }
            }
            case SENSOR_MODE -> {
                List<ComponentKey> arrays = ports.readings().sensorArrays(ship);
                if (arrays.isEmpty()) {
                    return Optional.of("she has no sensor array");
                }
                for (ComponentKey array : arrays) {
                    add(out, rule, action, StationCommandKinds.SENSOR_SET_MODE, new CommandTarget.OnComponent(array),
                            new CommandPayload.SensorModePayload(SensorMode.values()[a]), now);
                }
            }
            case TRACTOR_RELEASE -> add(out, rule, action, StationCommandKinds.TRACTOR_SET_MODE_ALL, onShip,
                    new CommandPayload.TractorModePayload(TractorMode.RELEASE, TractorAim.BORESIGHT), now);
            case VIEWSCREEN -> add(out, rule, action, StationCommandKinds.VIEWSCREEN_REQUEST_VIEW, CommandTarget.NONE,
                    new CommandPayload.ViewerRequestPayload(ViewerRequest.values()[a]), now);
        }
        return Optional.empty();
    }

    private static void add(List<Pending> out, AutomationRule rule, AutomationAction action, StationCommandKind kind,
            CommandTarget target, CommandPayload payload, TickStamp now) {
        boolean disengage = action.kind() == AutomationActionKind.ENGAGE_ALL && action.first() == 0;
        out.add(new Pending(rule.id(), action.kind().roles(), kind, target, payload, action.describe(), now.tick(),
                disengage));
    }

    // -----------------------------------------------------------------
    // Seats and presses
    // -----------------------------------------------------------------

    private void press(ShipRun run, TickStamp now) {
        if (run.seat != null) {
            Seat seat = run.seat;
            ports.gateway().touch(seat.key, now);
            if (seat.pending.isEmpty() || now.tick() - seat.opened > ANSWER_TIMEOUT_TICKS
                    || ports.gateway().leaseOf(seat.key).isEmpty()) {
                for (Pending lost : seat.pending.values()) {
                    outcome(run, lost, now, Optional.of("no answer came back from the ship"));
                }
                close(run, now);
            }
            return;
        }
        if (run.outbox.isEmpty()) {
            return;
        }
        Pending head = run.outbox.peekFirst();
        Optional<ShipHandle> handle = handleOf(run.ship);
        if (handle.isEmpty()) {
            abandon(run, now, "the ship is not active");
            return;
        }
        Choice choice = choose(run.ship, head);
        if (choice.station.isEmpty()) {
            if (choice.attended && now.tick() - head.queuedAt < SEAT_WAIT_TICKS) {
                run.rule(head.ruleId).set(AutomationRuleState.WAITING, "waiting: " + choice.why);
                return;
            }
            run.outbox.removeFirst();
            outcome(run, head, now, Optional.of(choice.why));
            return;
        }
        StationDescriptor station = choice.station.orElseThrow();
        long slot = nextSlot;
        nextSlot = (nextSlot + 1) % (1L << 23);
        SessionKey key = new SessionKey(SESSION_BASE + slot, nextIncarnation++);
        StationResult<StationSession> opened = ports.gateway().openSession(key, actorOf(run.ship),
                handle.orElseThrow(), station.id(), StationAccessMode.SERVER, now);
        if (!opened.isAvailable()) {
            run.outbox.removeFirst();
            outcome(run, head, now, Optional.of(LumenExplanations.of(opened.fault().orElseThrow().code())));
            return;
        }
        Seat seat = new Seat(key, run.ship, station, handle.orElseThrow(), now.tick());
        // Registered before its lease is taken, so its own acquisition is recognised as its own.
        seats.put(key, seat);
        run.seat = seat;
        StationResult<ControlLease> lease = head.disengage
                ? ports.gateway().reclaim(key, now, LeaseYield.Claim.DISENGAGE)
                : ports.gateway().acquire(key, now);
        if (!lease.isAvailable()) {
            run.outbox.removeFirst();
            outcome(run, head, now, Optional.of(LumenExplanations.of(lease.fault().orElseThrow().code())));
            close(run, now);
            return;
        }
        int sent = 0;
        while (!run.outbox.isEmpty() && sent < MAX_SUBMITS_PER_TICK
                && run.outbox.peekFirst().roles.contains(station.role())) {
            Pending command = run.outbox.removeFirst();
            long sequence = seat.nextSequence++;
            CommandAcknowledgement submitted = ports.gateway().submit(new CommandEnvelope(key, sequence,
                    command.kind, handle.orElseThrow(), station.id(), command.target, command.payload), now);
            sent++;
            if (submitted.status() == CommandStatus.REJECTED) {
                outcome(run, command, now, Optional.of(LumenExplanations.of(
                        submitted.reason().orElse(StationFaultCode.MALFORMED))));
            } else {
                seat.pending.put(sequence, command);
            }
        }
        if (seat.pending.isEmpty()) {
            close(run, now);
        }
    }

    /** Which console an action is pressed at, or why none may be used now. */
    private Choice choose(ShipKey ship, Pending command) {
        List<String> attendedBy = new ArrayList<>();
        for (StationRole role : command.roles) {
            List<StationDescriptor> consoles = ports.stations().stationsOf(ship, role);
            if (consoles.isEmpty()) {
                continue;
            }
            String held = heldBy(ship, role, consoles, command.disengage);
            if (held != null) {
                attendedBy.add(held);
                continue;
            }
            return new Choice(consoles.stream().min(Comparator.comparingLong(console -> console.id().value())),
                    false, "");
        }
        if (attendedBy.isEmpty()) {
            return new Choice(Optional.empty(), false, "she has no " + roleWords(command.roles.get(0))
                    + " console");
        }
        return new Choice(Optional.empty(), true, String.join("; ", attendedBy));
    }

    /** Who holds a role on a ship, in words, or null when nobody but this engine does. */
    private String heldBy(ShipKey ship, StationRole role, List<StationDescriptor> consoles, boolean disengage) {
        for (StationDescriptor console : consoles) {
            for (ControlLease lease : ports.gateway().leasesAt(console.id())) {
                if (seats.containsKey(lease.holder())) {
                    return "another of this ship's rules is using the " + roleWords(role) + " console";
                }
                boolean automation = ports.gateway().yieldingSeat(lease.holder());
                if (ports.keeper() instanceof LeaseYield keeper && keeper.ownsSession(lease.holder())) {
                    // A kept course is handed to whoever takes the Helm, still flying (ADR-0091), and handed back to
                    // the keeper when this rule's seat stands up, so a rule may take the Helm from it.
                    continue;
                }
                if (disengage && automation) {
                    // DISENGAGE claims Tactical as the console's key does: standing ENGAGE ALL down is the action.
                    continue;
                }
                return automation ? "an automation holds the " + roleWords(role) + " console"
                        : "a crew member holds the " + roleWords(role) + " console";
            }
        }
        for (ConsoleClaims.Claim claim : ports.gateway().claimsOn(ship)) {
            if (claim.console().equals(role) && !seats.containsKey(claim.holder())) {
                return "the " + roleWords(role) + " console's controls are claimed";
            }
        }
        return null;
    }

    private void answer(List<CommandAcknowledgement> drained, TickStamp now) {
        for (CommandAcknowledgement ack : drained) {
            Seat seat = seats.get(ack.session());
            if (seat == null) {
                continue;
            }
            Pending command = seat.pending.remove(ack.sequence());
            ShipRun run = ships.get(seat.ship);
            if (command == null || run == null) {
                continue;
            }
            outcome(run, command, now, ack.status() == CommandStatus.APPLIED ? Optional.empty()
                    : Optional.of(LumenExplanations.of(ack.reason().orElse(StationFaultCode.MALFORMED))));
        }
    }

    private void outcome(ShipRun run, Pending command, TickStamp now, Optional<String> refusal) {
        RuleRun state = run.rule(command.ruleId);
        AutomationRule rule = ports.book().of(run.ship).rule(command.ruleId).orElse(null);
        String words = command.words + (refusal.isEmpty() ? ": done" : ": refused - " + refusal.orElseThrow());
        if (rule != null) {
            run.journal(now, rule, words);
        } else if (command.ruleId == 0) {
            run.journal(now, CONSOLE, words);
        }
        if (refusal.isPresent()) {
            state.set(AutomationRuleState.BLOCKED, words);
        } else if (state.state == AutomationRuleState.WAITING || state.state == AutomationRuleState.ACTIVE) {
            state.set(AutomationRuleState.ACTIVE, words);
        }
    }

    private void close(ShipRun run, TickStamp now) {
        Seat seat = run.seat;
        if (seat == null) {
            return;
        }
        run.seat = null;
        if (seat.station.role().equals(dev.voidcraft.model.station.StationRoles.HELM)) {
            // A rule that set a course stands up from the Helm as a pilot does: the course keeper takes it on, while
            // her course-keeper switch is on, and the autopilot does not let go because a rule's seat closed.
            ports.keeper().keep(seat.key, now);
        }
        seats.remove(seat.key);
        ports.gateway().release(seat.key, now);
        ports.gateway().closeSession(seat.key, now);
    }

    private void abandon(ShipRun run, TickStamp now, String why) {
        for (Pending dropped : run.outbox) {
            run.rule(dropped.ruleId).set(AutomationRuleState.WAITING, "not sent: " + why);
        }
        run.outbox.clear();
        close(run, now);
    }

    private boolean active(ShipKey ship) {
        var state = ports.directory().stateOf(ship);
        return state.isAvailable() && state.orElseThrow() == ShipLifecycleState.ACTIVE
                && ports.directory().resolve(ship).isAvailable();
    }

    private Optional<ShipHandle> handleOf(ShipKey ship) {
        if (!active(ship)) {
            return Optional.empty();
        }
        return Optional.of(ports.directory().resolve(ship).orElseThrow());
    }

    private static String roleWords(StationRole role) {
        return role.path().replace('_', ' ');
    }

    // -----------------------------------------------------------------
    // The crew outranks it
    // -----------------------------------------------------------------

    /**
     * A crew member, or any other seat, claims a console of a role one of its seats sits at: it gives the seat up at
     * once. What that seat had sent and not yet had answered is reported as interrupted.
     */
    @Override
    public boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick) {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(claimant, "claimant");
        if (seats.containsKey(claimant)) {
            return false;
        }
        Optional<StationDescriptor> claimed = ports.gateway().descriptor(station);
        if (claimed.isEmpty()) {
            return false;
        }
        for (Seat seat : List.copyOf(seats.values())) {
            if (seat.ship.equals(claimed.orElseThrow().ship())
                    && seat.station.role().equals(claimed.orElseThrow().role())) {
                ShipRun run = ships.get(seat.ship);
                if (run != null) {
                    for (Pending lost : seat.pending.values()) {
                        outcome(run, lost, tick, Optional.of("a crew member took the "
                                + roleWords(seat.station.role()) + " console first"));
                    }
                    close(run, tick);
                } else {
                    seats.remove(seat.key);
                    ports.gateway().release(seat.key, tick);
                    ports.gateway().closeSession(seat.key, tick);
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean ownsSession(SessionKey session) {
        return seats.containsKey(Objects.requireNonNull(session, "session"));
    }

    // -----------------------------------------------------------------
    // What the console shows
    // -----------------------------------------------------------------

    /**
     * Where each of a ship's rules stands.
     *
     * @param ship the ship
     * @return one status per rule, in the rule set's order
     */
    public List<RuleStatus> status(ShipKey ship) {
        AutomationRuleSet set = ports.book().of(Objects.requireNonNull(ship, "ship"));
        ShipRun run = ships.get(ship);
        boolean suspended = ports.sides().owns(ship);
        boolean rulesOn = set.switches().on(AutomationSwitch.CUSTOM_RULES);
        List<RuleStatus> statuses = new ArrayList<>();
        for (AutomationRule rule : set.rules()) {
            RuleRun state = run == null ? null : run.rules.get(rule.id());
            long last = state == null ? Long.MIN_VALUE : state.lastFired;
            int firings = state == null ? 0 : state.firings;
            if (!rule.enabled()) {
                statuses.add(new RuleStatus(rule.id(), AutomationRuleState.DISABLED, "switched off", last, firings));
            } else if (suspended) {
                statuses.add(new RuleStatus(rule.id(), AutomationRuleState.SUSPENDED,
                        "not run while a Fleet Battle holds the ship", last, firings));
            } else if (!rulesOn) {
                statuses.add(new RuleStatus(rule.id(), AutomationRuleState.DISABLED,
                        "custom rules are switched off on this ship", last, firings));
            } else if (state == null || !state.enabledSeen) {
                statuses.add(new RuleStatus(rule.id(), AutomationRuleState.ARMED,
                        "watching: " + rule.trigger().describe(), last, firings));
            } else {
                statuses.add(new RuleStatus(rule.id(), state.state, state.reason, last, firings));
            }
        }
        return List.copyOf(statuses);
    }

    /**
     * The ship's journal of firings and refusals, newest last.
     *
     * @param ship the ship
     * @return at most {@value #JOURNAL_LINES} lines
     */
    public List<String> journal(ShipKey ship) {
        ShipRun run = ships.get(Objects.requireNonNull(ship, "ship"));
        return run == null ? List.of() : List.copyOf(run.journal);
    }

    /**
     * What it is doing for a ship right now, for {@code inspect automation}.
     *
     * @param ship the ship
     * @return one line
     */
    public String describe(ShipKey ship) {
        ShipRun run = ships.get(Objects.requireNonNull(ship, "ship"));
        if (run == null) {
            return "rules: not running";
        }
        String seat = run.seat == null ? "no seat" : "seat " + run.seat.key.session() + " at "
                + roleWords(run.seat.station.role()) + " console " + run.seat.station.id().value() + " with "
                + run.seat.pending.size() + " command(s) unanswered";
        return String.format(Locale.ROOT, "rules: %s, %d command(s) queued, %s",
                run.suspended ? "suspended (Fleet Battle)" : "running", run.outbox.size(), seat);
    }

    // -----------------------------------------------------------------

    private record Choice(Optional<StationDescriptor> station, boolean attended, String why) {
    }

    private record Pending(int ruleId, List<StationRole> roles, StationCommandKind kind, CommandTarget target,
            CommandPayload payload, String words, long queuedAt, boolean disengage) {
    }

    private static final class Seat {
        final SessionKey key;
        final ShipKey ship;
        final StationDescriptor station;
        final ShipHandle handle;
        final long opened;
        final Map<Long, Pending> pending = new LinkedHashMap<>();
        long nextSequence = 1;

        Seat(SessionKey key, ShipKey ship, StationDescriptor station, ShipHandle handle, long opened) {
            this.key = key;
            this.ship = ship;
            this.station = station;
            this.handle = handle;
            this.opened = opened;
        }
    }

    /** One rule's run-time memory. Not saved: after a restart every rule is armed afresh. */
    static final class RuleRun {
        AutomationRuleState state = AutomationRuleState.ARMED;
        String reason = "";
        boolean enabledSeen;
        boolean conditionsWere;
        boolean runaway;
        long lastFired = Long.MIN_VALUE;
        long cooldownUntil = Long.MIN_VALUE;
        long lastInterval;
        int firings;
        final Deque<Long> firedAt = new ArrayDeque<>();

        /**
         * Takes this evaluation as the rule's baseline. A runaway is rearmed; an outcome its last firing reported
         * (waiting, refused, carried out) is kept for the crew to read until it fires again.
         */
        void arm(TickStamp now, boolean holds, String watching) {
            boolean wasRunaway = runaway;
            enabledSeen = true;
            runaway = false;
            firedAt.clear();
            conditionsWere = holds;
            lastInterval = now.tick();
            if (wasRunaway || state == AutomationRuleState.DISABLED || state == AutomationRuleState.ARMED) {
                set(AutomationRuleState.ARMED, watching);
            }
        }

        void disable() {
            enabledSeen = false;
            set(AutomationRuleState.DISABLED, "switched off");
        }

        void set(AutomationRuleState next, String why) {
            state = next;
            reason = why;
        }
    }

    private static final class ShipRun {
        final ShipKey ship;
        final Map<Integer, RuleRun> rules = new HashMap<>();
        final Deque<Pending> outbox = new ArrayDeque<>();
        final Deque<String> journal = new ArrayDeque<>();
        AutomationSnapshot last;
        Seat seat;
        boolean suspended;
        long revision = -1;

        ShipRun(ShipKey ship) {
            this.ship = ship;
        }

        RuleRun rule(int id) {
            return rules.computeIfAbsent(id, key -> new RuleRun());
        }

        boolean queued(int id) {
            return outbox.stream().anyMatch(command -> command.ruleId == id)
                    || (seat != null && seat.pending.values().stream().anyMatch(command -> command.ruleId == id));
        }

        /** Drops the memory of rules that are gone, and rearms rules an edit changed. */
        void forget(AutomationRuleSet set) {
            if (set.revision() == revision) {
                return;
            }
            revision = set.revision();
            Set<Integer> ids = new java.util.HashSet<>();
            for (AutomationRule rule : set.rules()) {
                ids.add(rule.id());
            }
            rules.keySet().retainAll(ids);
            outbox.removeIf(command -> command.ruleId != 0 && !ids.contains(command.ruleId));
            for (RuleRun state : rules.values()) {
                state.enabledSeen = false;
            }
        }

        void journal(TickStamp now, AutomationRule rule, String line) {
            journal(now, rule.name(), line);
        }

        void journal(TickStamp now, String name, String line) {
            journal.addLast(String.format(Locale.ROOT, "t%d %s: %s", now.tick(), name, line));
            while (journal.size() > JOURNAL_LINES) {
                journal.removeFirst();
            }
        }
    }
}
