package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Decides the Tactical console's Banks page (Issue #272, ADR-0071) from this seat's own projections:
 * its readiness report, its last bank fire, and its target read-out.
 *
 * <p>Pure and engine-agnostic, on {@link TacticalConsolePresentation}'s rules: every word is a lang
 * key, every value is something the server sent this seat, and nothing is predicted that the server
 * did not already say. A bank's FIRE key is live exactly when the report says some mount of it would
 * fire now — at the seat's target when it holds one (ready <em>and</em> bearing), along its facing
 * when it holds none — and otherwise greyed, with the bank's own status word beside it saying why.
 * A live key is still only a request: what fires, and why the rest did not, is the server's answer,
 * shown on the salvo line when it comes back.
 */
public final class TacticalBanksPresentation {

    private TacticalBanksPresentation() {
    }

    /**
     * The Banks page.
     *
     * @param readiness this seat's readiness report, empty before one has arrived
     * @param salvo this seat's last bank fire, empty before one was answered
     * @param target this seat's target read-out
     * @return the page
     */
    public static TacticalBanksView viewOf(
            Optional<TacticalReadinessProjection> readiness, Optional<SalvoResult> salvo, TargetStatus target) {
        return viewOf(readiness, salvo, Optional.empty(), FireFeedbackPresentation.lineOf(Optional.empty(), 0L),
                target);
    }

    /**
     * The Banks page, whose answer row shows the seat's newest answer: its last bank fire, or a
     * single-mount press answered after it (the command bar's Fire and Launch keys still work beside
     * the page). Both carry the command's own sequence, which the server issues in order, so newer
     * is the server's order, not arrival order.
     *
     * @param readiness this seat's readiness report, empty before one has arrived
     * @param salvo this seat's last bank fire, empty before one was answered
     * @param latest this seat's newest single-mount result
     * @param latestLine that result as the firing-feedback line words it
     * @param target this seat's target read-out
     * @return the page
     */
    public static TacticalBanksView viewOf(
            Optional<TacticalReadinessProjection> readiness,
            Optional<SalvoResult> salvo,
            Optional<FireResult> latest,
            FireFeedbackPresentation.Line latestLine,
            TargetStatus target) {
        Objects.requireNonNull(readiness, "readiness");
        Objects.requireNonNull(salvo, "salvo");
        Objects.requireNonNull(latest, "latest");
        Objects.requireNonNull(latestLine, "latestLine");
        Objects.requireNonNull(target, "target");
        TacticalReading answer = latest.isPresent()
                && (salvo.isEmpty() || latest.get().sequence() > salvo.get().sequence())
                ? TacticalReading.known(latestLine.text(), latestLine.state())
                : salvoReading(salvo);
        List<ConsoleText> header = headerOf(target);
        ConsoleState targetState = target.target().isPresent() && target.targetHeld()
                ? ConsoleState.SELECTED
                : ConsoleState.DISABLED;
        boolean targetKnown = readiness.map(TacticalReadinessProjection::targetKnown).orElse(false);
        if (readiness.isEmpty()) {
            ConsoleText noReport = ConsoleText.of("voidcraft.tactical.banks.no_report");
            TacticalBanksView.Command waiting = new TacticalBanksView.Command(false, noReport);
            return new TacticalBanksView(header, targetState, false, List.of(), noReport, List.of(), 0,
                    waiting, waiting, waiting, waiting, answer, waiting);
        }
        TacticalReadinessProjection report = readiness.get();
        List<TacticalBanksView.BankRow> banks = new ArrayList<>(report.banks().size());
        int energyReadyBearing = 0;
        int energyReady = 0;
        int tubesReadyBearing = 0;
        int phasersReadyBearing = 0;
        int phasersReady = 0;
        for (BankReadiness bank : report.banks()) {
            banks.add(bankRow(bank, targetKnown));
            if (bank.bank().family() == BankFamily.LAUNCHER) {
                tubesReadyBearing += bank.readyBearing();
            } else {
                energyReadyBearing += bank.readyBearing();
                energyReady += bank.ready();
            }
            if (bank.bank().family() == BankFamily.PHASER) {
                phasersReadyBearing += bank.readyBearing();
                phasersReady += bank.ready();
            }
        }
        List<TacticalBanksView.MountRow> mounts = new ArrayList<>();
        for (WeaponMountReadiness weapon : report.weapons()) {
            boolean live = weapon.ready() && (!targetKnown || weapon.bearing());
            mounts.add(new TacticalBanksView.MountRow(FireMount.WEAPON, weapon.slot(),
                    ConsoleText.of("voidcraft.tactical.banks.mount.weapon", glyph(weapon.grade()), weapon.slot(),
                            ConsoleText.of(keyOf("voidcraft.tactical.weapon_kind", weapon.kind().name()))),
                    mountStatus(TacticalConsolePresentation.weaponStatus(weapon), weapon.ready(), weapon.bearing(),
                            targetKnown),
                    weapon.bearing(),
                    new TacticalBanksView.Command(live, ConsoleText.of(live
                            ? "voidcraft.tactical.banks.mount.fire"
                            : "voidcraft.tactical.banks.mount.cannot"))));
        }
        for (LauncherReadiness launcher : report.launchers()) {
            boolean live = launcher.ready() && targetKnown && launcher.bearing();
            mounts.add(new TacticalBanksView.MountRow(FireMount.LAUNCHER, launcher.slot(),
                    ConsoleText.of("voidcraft.tactical.banks.mount.launcher", glyph(launcher.grade()), launcher.slot(),
                            ConsoleText.of(keyOf("voidcraft.tactical.munition", launcher.chambered().name()))),
                    mountStatus(TacticalConsolePresentation.launcherStatus(launcher), launcher.ready(),
                            launcher.bearing(), targetKnown),
                    launcher.bearing(),
                    new TacticalBanksView.Command(live,
                            ConsoleText.of(live ? "voidcraft.tactical.banks.mount.launch"
                                    : targetKnown ? "voidcraft.tactical.banks.mount.cannot"
                                    : "voidcraft.tactical.banks.needs_target"))));
        }
        return new TacticalBanksView(header, targetState, targetKnown, banks,
                ConsoleText.of("voidcraft.tactical.banks.none"), mounts,
                report.omittedWeapons() + report.omittedLaunchers(),
                aimedOrAhead(targetKnown, energyReadyBearing + tubesReadyBearing, energyReady,
                        "voidcraft.tactical.banks.fire_all_bearing.tooltip",
                        "voidcraft.tactical.banks.fire_all_bearing.nothing",
                        "voidcraft.tactical.banks.fire_all_bearing.ahead",
                        "voidcraft.tactical.banks.fire_all_bearing.none_ready"),
                allCommand(targetKnown, tubesReadyBearing, "voidcraft.tactical.banks.torpedo_salvo.tooltip",
                        "voidcraft.tactical.banks.torpedo_salvo.nothing"),
                aimedOrAhead(targetKnown, phasersReadyBearing, phasersReady, "voidcraft.tactical.banks.phasers.tooltip",
                        "voidcraft.tactical.banks.phasers.nothing", "voidcraft.tactical.banks.phasers.ahead",
                        "voidcraft.tactical.banks.phasers.none_ready"),
                new TacticalBanksView.Command(!report.pointDefense().isEmpty() || report.omittedPointDefense() > 0,
                        ConsoleText.of(report.pointDefense().isEmpty() ? "voidcraft.tactical.banks.point_defense.none"
                                : "voidcraft.tactical.banks.point_defense.all")),
                answer,
                barrageCommand(report.weapons()));
    }

    /**
     * The BARRAGE key (Issue #716): live while a Capital flak cannon is ready to fire one; otherwise it says whether
     * the ship has none or why its Capital cannons are holding. Light and Standard cannons never Barrage.
     *
     * @param weapons the readiness report's weapon mounts
     * @return the key
     */
    static TacticalBanksView.Command barrageCommand(List<WeaponMountReadiness> weapons) {
        boolean carried = false;
        for (WeaponMountReadiness weapon : weapons) {
            if (weapon.kind() == dev.voidcraft.model.weapon.WeaponKind.FLAK
                    && dev.voidcraft.model.weapon.FlakTuning.barrageAllowed(weapon.grade())) {
                carried = true;
                if (weapon.ready()) {
                    return new TacticalBanksView.Command(true,
                            ConsoleText.of("voidcraft.tactical.banks.barrage.tooltip"));
                }
            }
        }
        return new TacticalBanksView.Command(false, ConsoleText.of(carried
                ? "voidcraft.tactical.banks.barrage.holding"
                : "voidcraft.tactical.banks.barrage.none"));
    }

    /**
     * The target header: what is designated and the lock on it, then why a lock is not holding and how
     * many other locks are held. The read-out's range-and-bearing line is left to the sections and the
     * view, which measure it from where the operator stands; the page says what to shoot, not where.
     */
    static List<ConsoleText> headerOf(TargetStatus target) {
        List<ConsoleText> lines = target.lines();
        if (target.target().isEmpty() || lines.size() < 3) {
            return lines;
        }
        List<ConsoleText> header = new ArrayList<>(lines.size() - 1);
        header.add(lines.get(0));
        header.add(lines.get(1));
        header.addAll(lines.subList(3, lines.size()));
        return header;
    }

    /** One bank's row. */
    static TacticalBanksView.BankRow bankRow(BankReadiness bank, boolean targetKnown) {
        ConsoleText name = ConsoleText.of("voidcraft.tactical.banks.bank",
                ConsoleText.of(keyOf("voidcraft.tactical.banks.sector", bank.bank().sector().name())),
                ConsoleText.of(keyOf("voidcraft.tactical.banks.family", bank.bank().family().name())));
        TacticalReading ready = TacticalReading.known(
                ConsoleText.of("voidcraft.tactical.banks.ready_value", bank.ready(), bank.mounts()),
                bank.ready() == bank.mounts() ? ConsoleState.NORMAL
                        : bank.ready() == 0 ? ConsoleState.CRITICAL : ConsoleState.WARNING);
        TacticalReading bearing = targetKnown
                ? TacticalReading.known(ConsoleText.of("voidcraft.tactical.banks.bearing_value", bank.bearing()),
                        bank.bearing() > 0 ? ConsoleState.SELECTED : ConsoleState.WARNING)
                : word("voidcraft.tactical.banks.no_bearing", ConsoleState.DISABLED);
        boolean guided = bank.bank().family() == BankFamily.LAUNCHER;
        int wouldFire = targetKnown ? bank.readyBearing() : guided ? 0 : bank.ready();
        TacticalReading status = bankStatus(bank, targetKnown);
        ConsoleText tooltip;
        if (wouldFire > 0) {
            tooltip = ConsoleText.of(targetKnown ? "voidcraft.tactical.banks.fire.at_target"
                    : "voidcraft.tactical.banks.fire.blind", wouldFire);
        } else if (guided && !targetKnown) {
            tooltip = ConsoleText.of("voidcraft.tactical.banks.needs_target");
        } else {
            tooltip = ConsoleText.of("voidcraft.tactical.banks.fire.cannot", status.text());
        }
        return new TacticalBanksView.BankRow(bank.bank(), glyph(bank.grade()), name, ready, bearing, status,
                new TacticalBanksView.Command(wouldFire > 0, tooltip));
    }

    /**
     * A bank's one word: NOT BEARING when the seat's target lies outside every mount's arc, READY when
     * a mount would fire now, and otherwise why its mounts are holding.
     */
    static TacticalReading bankStatus(BankReadiness bank, boolean targetKnown) {
        if (targetKnown && bank.bearing() == 0) {
            return word("voidcraft.tactical.banks.status.not_bearing", ConsoleState.WARNING);
        }
        int wouldFire = targetKnown ? bank.readyBearing() : bank.ready();
        if (wouldFire > 0) {
            return word("voidcraft.tactical.banks.status.ready", ConsoleState.NORMAL);
        }
        return holdReading(bank.hold(), bank.cooldownSeconds());
    }

    static TacticalReading holdReading(BankHold hold, int seconds) {
        return switch (hold) {
            case NONE -> word("voidcraft.tactical.banks.status.ready", ConsoleState.NORMAL);
            case COOLING -> TacticalReading.known(seconds > 0
                    ? ConsoleText.of("voidcraft.tactical.banks.status.cooling_for", seconds)
                    : ConsoleText.of("voidcraft.tactical.banks.status.cooling"), ConsoleState.STALE);
            case RELOADING -> TacticalReading.known(seconds > 0
                    ? ConsoleText.of("voidcraft.tactical.banks.status.reloading_for", seconds)
                    : ConsoleText.of("voidcraft.tactical.banks.status.reloading"), ConsoleState.WARNING);
            case NO_POWER -> word("voidcraft.tactical.banks.status.no_power", ConsoleState.CRITICAL);
            case OVERHEATED -> word("voidcraft.tactical.banks.status.overheated", ConsoleState.CRITICAL);
            case OFFLINE -> word("voidcraft.tactical.banks.status.offline", ConsoleState.CRITICAL);
        };
    }

    /** A mount's word on the list: NOT BEARING first, when that is what keeps a ready mount from firing. */
    private static TacticalReading mountStatus(
            TacticalReading own, boolean ready, boolean bearing, boolean targetKnown) {
        if (ready && targetKnown && !bearing) {
            return word("voidcraft.tactical.banks.status.not_bearing", ConsoleState.WARNING);
        }
        return own;
    }

    /**
     * A key that fires at the target when there is one and along the facings when there is not
     * (ADR-0090): live with a target when something ready bears, and without one when something is ready.
     */
    private static TacticalBanksView.Command aimedOrAhead(boolean targetKnown, int readyBearing, int ready,
            String tooltipKey, String nothingKey, String aheadKey, String noneReadyKey) {
        if (targetKnown) {
            return readyBearing == 0
                    ? new TacticalBanksView.Command(false, ConsoleText.of(nothingKey))
                    : new TacticalBanksView.Command(true, ConsoleText.of(tooltipKey, readyBearing));
        }
        return ready == 0
                ? new TacticalBanksView.Command(false, ConsoleText.of(noneReadyKey))
                : new TacticalBanksView.Command(true, ConsoleText.of(aheadKey, ready));
    }

    private static TacticalBanksView.Command allCommand(
            boolean targetKnown, int readyBearing, String tooltipKey, String nothingKey) {
        if (!targetKnown) {
            return new TacticalBanksView.Command(false, ConsoleText.of("voidcraft.tactical.banks.needs_target"));
        }
        if (readyBearing == 0) {
            return new TacticalBanksView.Command(false, ConsoleText.of(nothingKey));
        }
        return new TacticalBanksView.Command(true, ConsoleText.of(tooltipKey, readyBearing));
    }

    /**
     * The salvo line: what the server said the seat's last bank fire did — how many mounts fired and
     * hit, and, for every one that did not fire, why, in the planner's and the weapon's own words.
     */
    public static TacticalReading salvoReading(Optional<SalvoResult> salvo) {
        if (salvo.isEmpty()) {
            return word("voidcraft.tactical.banks.salvo.none", ConsoleState.DISABLED);
        }
        SalvoResult result = salvo.get();
        if (result.refused().isPresent()) {
            return TacticalReading.known(ConsoleText.of("voidcraft.tactical.banks.salvo.refused",
                    refusalText(result.refused().get())), ConsoleState.CRITICAL);
        }
        int fired = result.total(SalvoCount.FIRED);
        ConsoleText line =
                ConsoleText.of("voidcraft.tactical.banks.salvo.fired", fired, result.total(SalvoCount.HIT));
        boolean refusedAny = false;
        for (SalvoCount count : SalvoCount.values()) {
            if (count == SalvoCount.FIRED || count == SalvoCount.HIT || result.total(count) == 0) {
                continue;
            }
            refusedAny = true;
            line = ConsoleText.of("voidcraft.tactical.banks.salvo.join", line,
                    ConsoleText.of(keyOf("voidcraft.tactical.banks.count", count.name()), result.total(count)));
        }
        ConsoleState state = fired == 0
                ? ConsoleState.CRITICAL
                : refusedAny ? ConsoleState.WARNING : ConsoleState.NORMAL;
        return TacticalReading.known(line, state);
    }

    private static TacticalReading word(String key, ConsoleState state) {
        return TacticalReading.known(ConsoleText.of(key), state);
    }

    /** A refusal in a gunner's words: the fire-result channel's own. */
    static ConsoleText refusalText(FireRefusal refusal) {
        return ConsoleText.of(keyOf("voidcraft.fire.refusal", refusal.name()));
    }

    /** The class glyph a bank or mount row starts with. */
    static ConsoleText glyph(ComponentGrade grade) {
        return ConsoleText.of(keyOf("voidcraft.tactical.banks.class", grade.name()));
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }
}
