package dev.voidcraft.bootstrap.automation;

import dev.voidcraft.application.automation.AutomationReadings;
import dev.voidcraft.application.automation.CourseKeeper;
import dev.voidcraft.application.automation.EngageAllAutomation;
import dev.voidcraft.application.automation.ReturnFireAutomation;
import dev.voidcraft.application.automation.ShipAutomationRules;
import dev.voidcraft.contract.automation.AutomationConsoleView;
import dev.voidcraft.contract.automation.AutomationConsoleView.Lamp;
import dev.voidcraft.domain.automation.ShipAutomationBook;
import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationRuleSet;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.EngagementPhase;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Builds what a seat at an Automation Console is shown (ADR-0147 D5, D8): one card per existing automation, the
 * ship's switches, her crew-made rules with where each stands, the journal, and the cells her breakers, doors and
 * airlocks sit at for the editor's picker. Everything is her own state, read from the automations' and systems' own
 * views; nothing names another ship or a contact.
 */
@CalledOn(ThreadRole.GAME)
public final class AutomationConsoleProjector {

    /** The most picker cells listed per kind. */
    public static final int CELLS_PER_KIND = 24;

    private final Sources sources;

    /**
     * Where each card reads from.
     *
     * @param book every ship's rules and switches
     * @param rules the rule engine
     * @param engageAll ENGAGE ALL
     * @param returnFire return fire
     * @param courseKeeper the course keeper
     * @param helm the Helm and its autopilot
     * @param pointDefense point-defense mounts
     * @param reactors reactor thermal state
     * @param sides which ships a Fleet Battle holds
     * @param readings the picker's cell lists
     * @param crew the crew framework, when it runs
     * @param computer each ship's computer status, empty when Lumen is not running
     */
    public record Sources(
            ShipAutomationBook book,
            ShipAutomationRules rules,
            EngageAllAutomation engageAll,
            ReturnFireAutomation returnFire,
            CourseKeeper courseKeeper,
            HelmSystem helm,
            PointDefenseSystem pointDefense,
            ReactorThermalSystem reactors,
            MatchSides sides,
            AutomationReadings readings,
            Supplier<Optional<CrewSystem>> crew,
            Function<ShipKey, Optional<ComputerStatus>> computer) {

        public Sources {
            Objects.requireNonNull(book, "book");
            Objects.requireNonNull(rules, "rules");
            Objects.requireNonNull(engageAll, "engageAll");
            Objects.requireNonNull(returnFire, "returnFire");
            Objects.requireNonNull(courseKeeper, "courseKeeper");
            Objects.requireNonNull(helm, "helm");
            Objects.requireNonNull(pointDefense, "pointDefense");
            Objects.requireNonNull(reactors, "reactors");
            Objects.requireNonNull(sides, "sides");
            Objects.requireNonNull(readings, "readings");
            Objects.requireNonNull(crew, "crew");
            Objects.requireNonNull(computer, "computer");
        }
    }

    /**
     * @param sources where each card reads from
     */
    public AutomationConsoleProjector(Sources sources) {
        this.sources = Objects.requireNonNull(sources, "sources");
    }

    /**
     * @param ship the console's ship
     * @param tick now
     * @return what its seat is shown
     */
    public AutomationConsoleView view(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        AutomationRuleSet set = sources.book().of(ship);
        boolean match = sources.sides().owns(ship);
        List<AutomationConsoleView.SwitchRow> switches = new ArrayList<>();
        for (AutomationSwitch which : AutomationSwitch.values()) {
            switches.add(new AutomationConsoleView.SwitchRow(which, set.switches().on(which)));
        }
        List<AutomationConsoleView.RuleRow> rules = new ArrayList<>();
        Map<Integer, ShipAutomationRules.RuleStatus> statuses = new java.util.HashMap<>();
        for (ShipAutomationRules.RuleStatus status : sources.rules().status(ship)) {
            statuses.put(status.id(), status);
        }
        for (AutomationRule rule : set.rules()) {
            ShipAutomationRules.RuleStatus status = statuses.get(rule.id());
            rules.add(new AutomationConsoleView.RuleRow(rule, status.state(), status.reason(), status.lastFiredTick(),
                    status.firings()));
        }
        List<String> journal = sources.rules().journal(ship);
        if (journal.size() > AutomationConsoleView.MAX_JOURNAL) {
            journal = journal.subList(journal.size() - AutomationConsoleView.MAX_JOURNAL, journal.size());
        }
        List<AutomationConsoleView.CellRow> cells = new ArrayList<>();
        for (AutomationActionKind kind : List.of(AutomationActionKind.BREAKER, AutomationActionKind.DOOR,
                AutomationActionKind.AIRLOCK)) {
            for (BlockCell cell : sources.readings().cellsOf(ship, kind, CELLS_PER_KIND)) {
                cells.add(new AutomationConsoleView.CellRow(kind, cell));
            }
        }
        return new AutomationConsoleView(set.revision(), tick.tick(), match, switches, systems(ship, set, match),
                rules, journal, cells);
    }

    private List<AutomationConsoleView.SystemRow> systems(ShipKey ship, AutomationRuleSet set, boolean match) {
        List<AutomationConsoleView.SystemRow> cards = new ArrayList<>();
        EngageAllAutomation.View engage = sources.engageAll().view(ship);
        cards.add(new AutomationConsoleView.SystemRow("ENGAGE ALL",
                engage.phase().active() ? Lamp.ACTIVE : Lamp.STANDBY,
                engage.phase() == EngagementPhase.OFF ? "off" : engage.phase().name().toLowerCase(Locale.ROOT),
                engage.phase().active() ? engage.rules().name().toLowerCase(Locale.ROOT).replace('_', ' ') + ", "
                        + engage.targetsEngaged() + " engaged, " + engage.hostilesHeld() + " held"
                        : engage.lastEnd().map(end -> "last: " + end.name().toLowerCase(Locale.ROOT)
                                .replace('_', ' ')).orElse("press ENGAGE ALL at Tactical, or use a rule")));
        // ADR-0187 D18: following a target through warp, one card per switch; the running follow's words go on the
        // card of the order it serves.
        WarpFollowReport follow = sources.engageAll().followReport(ship);
        boolean pursuing = engage.rules() == EngagementRules.PURSUIT;
        cards.add(warpFollowCard("PURSUE WARP FOLLOW", set.switches().on(AutomationSwitch.WARP_FOLLOW_PURSUIT), match,
                pursuing ? follow : WarpFollowReport.NONE));
        cards.add(warpFollowCard("ENGAGE ALL WARP FOLLOW", set.switches().on(AutomationSwitch.WARP_FOLLOW_ENGAGE),
                match, pursuing ? WarpFollowReport.NONE : follow));
        boolean returnOn = set.switches().on(AutomationSwitch.RETURN_FIRE);
        String returnDetail = sources.returnFire().describe(ship).orElse("answers whoever shoots at her");
        cards.add(match
                ? new AutomationConsoleView.SystemRow("RETURN FIRE", Lamp.BLOCKED, "off in Fleet Battle",
                        "automation the crew did not trigger stays out of a match")
                : !returnOn
                        ? new AutomationConsoleView.SystemRow("RETURN FIRE", Lamp.OFF, "switched off", returnDetail)
                        : new AutomationConsoleView.SystemRow("RETURN FIRE",
                                sources.returnFire().answering(ship) ? Lamp.ACTIVE : Lamp.STANDBY,
                                sources.returnFire().answering(ship) ? "answering" : "ready", returnDetail));
        boolean keeperOn = set.switches().on(AutomationSwitch.COURSE_KEEPER);
        String keeperDetail = sources.courseKeeper().describe(ship)
                .orElse("flies a course on after its pilot stands up");
        cards.add(new AutomationConsoleView.SystemRow("COURSE KEEPER",
                !keeperOn ? Lamp.OFF : sources.courseKeeper().keeping(ship) ? Lamp.ACTIVE : Lamp.STANDBY,
                !keeperOn ? "switched off" : sources.courseKeeper().keeping(ship) ? "keeping a course" : "ready",
                keeperDetail));
        AutopilotView autopilot = sources.helm().autopilotOf(ship);
        cards.add(new AutomationConsoleView.SystemRow("AUTOPILOT",
                autopilot.mode() == AutopilotMode.OFF ? Lamp.STANDBY : Lamp.ACTIVE,
                autopilot.mode().name().toLowerCase(Locale.ROOT),
                autopilot.mode() == AutopilotMode.OFF
                        ? autopilot.lastRelease().map(release -> "last let go: " + release.name()
                                .toLowerCase(Locale.ROOT).replace('_', ' ')).orElse("set from the Helm")
                        : autopilot.status().name().toLowerCase(Locale.ROOT).replace('_', ' ')));
        PointDefenseModeCounts pd = sources.pointDefense().modeCounts(ship);
        int mounts = pd.off() + pd.auto() + pd.manual();
        cards.add(new AutomationConsoleView.SystemRow("POINT DEFENSE",
                mounts == 0 ? Lamp.OFF : pd.auto() > 0 ? Lamp.ACTIVE : Lamp.STANDBY,
                mounts == 0 ? "none fitted" : pd.auto() + " of " + mounts + " auto",
                String.format(Locale.ROOT, "%d auto, %d manual, %d off", pd.auto(), pd.manual(), pd.off())));
        int scramming = 0;
        int reactorCount = 0;
        var thermal = sources.reactors().last(ship);
        if (thermal.isPresent()) {
            for (ReactorStatus reactor : thermal.orElseThrow().reactors().values()) {
                reactorCount++;
                if (reactor.profile().autoScramEnabled()) {
                    scramming++;
                }
            }
        }
        cards.add(new AutomationConsoleView.SystemRow("REACTOR AUTO-SCRAM",
                reactorCount == 0 ? Lamp.OFF : scramming > 0 ? Lamp.STANDBY : Lamp.OFF,
                reactorCount == 0 ? "no reactor" : scramming + " of " + reactorCount + " armed",
                "a safety interlock set by the reactor type; not switchable"));
        Optional<CrewSystem> crew = sources.crew().get();
        int actors = crew.map(system -> system.actorsOf(ship).size()).orElse(0);
        int tasks = crew.map(system -> system.tasksOf(ship).size()).orElse(0);
        cards.add(new AutomationConsoleView.SystemRow("DAMAGE CONTROL CREW",
                actors == 0 ? Lamp.OFF : tasks > 0 ? Lamp.ACTIVE : Lamp.STANDBY,
                actors == 0 ? "no crew enlisted" : actors + " crew", tasks + " task(s) on the board"));
        Optional<ComputerStatus> computer = sources.computer().apply(ship);
        cards.add(new AutomationConsoleView.SystemRow("SHIP COMPUTER",
                computer.filter(status -> status.availability().operational()).isPresent() ? Lamp.STANDBY
                        : Lamp.OFF,
                computer.map(status -> status.availability().name().toLowerCase(Locale.ROOT).replace('_', ' '))
                        .orElse("not running"),
                "Lumen; never needed by automation"));
        long enabled = set.rules().stream().filter(AutomationRule::enabled).count();
        boolean rulesOn = set.switches().on(AutomationSwitch.CUSTOM_RULES);
        cards.add(new AutomationConsoleView.SystemRow("CUSTOM RULES",
                match ? Lamp.BLOCKED : !rulesOn ? Lamp.OFF : enabled > 0 ? Lamp.ACTIVE : Lamp.STANDBY,
                match ? "suspended" : !rulesOn ? "switched off" : enabled + " of " + set.rules().size() + " on",
                sources.rules().describe(ship)));
        return cards;
    }

    /**
     * One follow-through-warp card (ADR-0187 D18).
     *
     * @param name the card's name
     * @param on whether her crew left that switch on
     * @param match whether a Fleet Battle holds her
     * @param report the follow's last report for this order, {@link WarpFollowReport#NONE} without one
     * @return the card
     */
    static AutomationConsoleView.SystemRow warpFollowCard(String name, boolean on, boolean match,
            WarpFollowReport report) {
        if (match) {
            return new AutomationConsoleView.SystemRow(name, Lamp.BLOCKED, "held in Fleet Battle",
                    "no ship of a match goes to warp");
        }
        if (!on) {
            return new AutomationConsoleView.SystemRow(name, Lamp.OFF, "switched off",
                    "her target is let go when she goes to warp");
        }
        boolean following = report.stage().holds();
        return new AutomationConsoleView.SystemRow(name, following ? Lamp.ACTIVE : Lamp.STANDBY,
                following ? "following" : "ready",
                report.said() ? report.words() : "follows her target through warp by her own warp scanner");
    }
}
