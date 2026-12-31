package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.List;

/** FIRE arms this order on this contact only. Every discharge still needs a new server acknowledgement. */
final class TacticalVolley {
    private long token, ship, sequence, next, requested, started;
    private AimSpec order;
    private Object readiness;
    private boolean waiting;
    private Picks armed, finished;
    private Handoff handoff;
    private int refusedBanks;
    private final int[] obstructed = new int[WeaponBank.COUNT];
    private String stop;

    String stoppedBy() {
        return stop;
    }

    private void cease(String reason) {
        hold();
        stop = reason;
    }

    boolean active() {
        return order != null;
    }

    record Progress(int total, int down, int left) {
    }

    // A vanished row is not evidence of damage. Keep only the selected, already disclosed identities.
    record Picks(AimSpec.Salvo salvo, List<TargetDesk.Part> rows) {
        static Picks capture(AimSpec.Salvo salvo, List<TargetDesk.Part> parts, List<PowerNetworkReading> networks) {
            var bus = network(salvo, networks);
            var rows = parts.stream().filter(part -> selected(salvo, bus, part)).toList();
            return new Picks(salvo, rows);
        }

        boolean confirmed(List<TargetDesk.Part> parts, List<PowerNetworkReading> networks) {
            return !salvo.whole() && matches(parts, networks, true);
        }

        boolean sameCells(List<TargetDesk.Part> parts, List<PowerNetworkReading> networks) {
            return matches(parts, networks, false);
        }

        private boolean matches(List<TargetDesk.Part> parts, List<PowerNetworkReading> networks, boolean offline) {
            if (rows.isEmpty()) {
                return false;
            }
            var bus = network(salvo, networks);
            boolean live = false;
            int index = 0;
            for (var part : parts) {
                if (!selected(salvo, bus, part)) {
                    continue;
                }
                if (index >= rows.size() || part.hp() < 0 || offline && part.hp() != 0) {
                    return false;
                }
                var old = rows.get(index++);
                if (old.hp() < 0 || old.cell() == null || !old.cell().equals(part.cell())
                        || part.index() != old.index() || part.type() != old.type()
                        || part.function() != old.function()) {
                    return false;
                }
                live |= old.hp() > 0;
            }
            return (!offline || live) && index == rows.size();
        }
    }

    boolean picksOffline() {
        return finished != null;
    }

    // Match TargetSolutionService.networkEntries on both the primary mask and the detailed survey.
    static PowerNetworkReading network(AimSpec.Salvo salvo, List<PowerNetworkReading> networks) {
        if (salvo != null && salvo.networkIndex() != 0) {
            for (var bus : networks) {
                if (bus.index() == salvo.networkIndex() && bus.version() == salvo.networkVersion()) {
                    return bus;
                }
            }
        }
        return null;
    }

    static boolean selected(AimSpec.Salvo salvo, PowerNetworkReading network, TargetDesk.Part part) {
        if (salvo == null || salvo.networkIndex() == 0) {
            return part.picked(salvo);
        }
        return network != null && part.on(network)
                && (part.type() == SubsystemClass.POWER_PLANT || part.type() == SubsystemClass.POWER_STORAGE
                || salvo.destroy() && part.type() == SubsystemClass.POWER);
    }

    static Progress progress(AimSpec.Salvo salvo, List<TargetDesk.Part> parts, List<PowerNetworkReading> networks) {
        var network = network(salvo, networks);
        int total = 0, down = 0, left = 0;
        for (var part : parts) {
            if (selected(salvo, network, part)) {
                total++;
                down += part.hp() == 0 ? 1 : 0;
                left += part.hp() > 0 ? 1 : 0;
            }
        }
        return new Progress(total, down, left);
    }

    static boolean disableComplete(AimSpec.Salvo salvo, boolean outOfFight) {
        return outOfFight && salvo != null && salvo.whole() && !salvo.destroy();
    }

    static boolean outOfFight(TacticalHoloFrame frame) {
        var reading = TargetDesk.contact(frame);
        return reading != null && reading.entriesOf(dev.voidcraft.model.sensor.KnowledgeField.COMBAT_STATUS)
                .stream().anyMatch(field -> dev.voidcraft.model.combat.ShipCombatStatus.disclosesOut(field.value()));
    }

    long started() {
        return started;
    }

    void hold() {
        order = null;
        handoff = null;
        armed = finished = null;
        waiting = false;
        refusedBanks = 0;
        java.util.Arrays.fill(obstructed, 0);
        readiness = null;
    }

    private static long latest(TacticalHoloFrame f) {
        return f.ship.flatMap(FireResultClientState::salvo).map(result -> result.sequence()).orElse(-1L);
    }

    // A charged mount may bear on a target beyond its reach. Such a bank cannot trigger
    // another automatic order on its own, even when a fresh readiness report arrives.
    static int refusedBanks(SalvoResult result) {
        int mask = 0;
        for (var bank : result.banks()) {
            if (bank.count(SalvoCount.FIRED) == 0 && (bank.count(SalvoCount.OUT_OF_RANGE) > 0
                    || bank.count(SalvoCount.OWN_HULL) > 0 && bank.count(SalvoCount.COOLING) == 0
                    || bank.count(SalvoCount.HELD) > 0
                    || bank.count(SalvoCount.CLOAKED) > 0)) {
                mask |= 1 << bank.bank().index();
            }
        }
        return mask;
    }

    void observeBanks(SalvoResult result) {
        refusedBanks = refusedBanks(result);
        java.util.Arrays.fill(obstructed, 0);
        for (var bank : result.banks()) {
            obstructed[bank.bank().index()] = bank.count(SalvoCount.OWN_HULL);
        }
    }

    // The status packet counts charged mounts in arc. A ready sibling behind the ship's
    // plating must not keep requesting fire while the unobstructed one is still charging.
    boolean canTrigger(WeaponBank bank, int readyBearing) {
        return readyBearing > obstructed[bank.index()] && (refusedBanks & 1 << bank.index()) == 0;
    }

    // The readiness packet and the fire reply arrive independently. Two requests can
    // straddle the same reload. Never treat a cycling bank as a rejected order.
    static boolean cycling(SalvoResult result) {
        if (result.refused().isPresent() || result.total(SalvoCount.COOLING) == 0) {
            return false;
        }
        for (var bank : result.banks()) {
            // An unrelated short-range weapon is common on FIRE ALL. Its rejection stays
            // latched independently while a different bank finishes recharging.
            if (bank.count(SalvoCount.OUT_OF_RANGE) > 0 && bank.count(SalvoCount.COOLING) > 0) {
                return false;
            }
            for (var count : SalvoCount.values()) {
                if (bank.count(count) > 0 && count != SalvoCount.COOLING && count != SalvoCount.NOT_BEARING
                        && count != SalvoCount.OWN_HULL && count != SalvoCount.OUT_OF_RANGE) {
                    return false;
                }
            }
        }
        return true;
    }

    enum Report {
        CURRENT, WAIT, EXPIRED
    }

    record Handoff(AimSpec.Salvo from, Picks expected, long sent) {
        Handoff acknowledged() {
            return from.equals(expected.salvo()) ? this : new Handoff(expected.salvo(), expected, sent);
        }

        Report check(AimSpec seen, boolean ready, long now) {
            if (now < sent || now - sent > 2000) {
                return Report.EXPIRED;
            }
            if (expected.salvo().equals(seen)) {
                return ready ? Report.CURRENT : Report.WAIT;
            }
            return from.equals(seen) ? Report.WAIT : Report.EXPIRED;
        }
    }

    void cancelHandoff() {
        if (handoff != null) {
            hold();
        }
    }

    // The three continuation keys in Tac are fire orders. The aim travels separately,
    // so a click cannot dispatch FIRE_ALL_BEARING against the previous solution.
    void follow(TacticalHoloScreen screen, TacticalHoloFrame f, List<TargetDesk.Part> parts,
            AimSpec.Salvo nextOrder, Runnable select) {
        if (finished == null || !sameOrder(screen, f, finished.salvo()) || !freshAnalysis(f, finished.salvo())
                || nextOrder.equals(finished.salvo()) || nextOrder.whole() && nextOrder.destroy()) {
            return;
        }
        var previous = finished.salvo();
        var networks = TargetDesk.networks(TargetDesk.contact(f));
        if (!finished.confirmed(parts, networks)) {
            return;
        }
        select.run();
        hold();
        if (f.lock == LockState.LOCKED) {
            stop = null;
            order = nextOrder;
            started = next = f.nowMs;
            handoff = new Handoff(previous, Picks.capture(nextOrder, parts, networks), started);
        }
    }

    // A drift-only report is published every 20 server ticks. Never fire during a gap.
    // Allow a late packet to arrive, but disarm completely after a second missed period.
    static Report freshness(int ticks) {
        return ticks <= 20 ? Report.CURRENT : ticks <= 40 ? Report.WAIT : Report.EXPIRED;
    }

    boolean ready(TacticalHoloFrame f) {
        return f.seatDesignates() && !f.foreignTarget && f.lock == LockState.LOCKED && f.ship.isPresent()
                && freshness(f.reportHeldTicks) == Report.CURRENT && f.banks.fireAllBearing().enabled()
                && f.readiness.filter(r -> r.targetKnown() && r.banks().stream().anyMatch(b ->
                        canTrigger(b.bank(), b.readyBearing())))
                        .isPresent();
    }

    void toggle(TacticalHoloScreen screen, TacticalHoloFrame f, List<TargetDesk.Part> parts) {
        if (active()) {
            hold();
            return;
        }
        if (!ready(f)) {
            return;
        }
        stop = null;
        order = TargetDesk.aim(f);
        if (!(order instanceof AimSpec.Salvo)) {
            hold();
            if (TargetDesk.aim(f) instanceof AimSpec.Area) {
                screen.send(TacticalBankButtons.FIRE_ALL_BEARING);
            }
            return;
        }
        ship = f.ship.orElseThrow();
        token = f.designated.token().value();
        started = f.nowMs;
        next = started;
        update(screen, f, parts);
    }

    void update(TacticalHoloScreen screen, TacticalHoloFrame f, List<TargetDesk.Part> parts) {
        if (finished != null && (!sameOrder(screen, f, finished.salvo()) || !freshAnalysis(f, finished.salvo())
                || !finished.confirmed(parts, TargetDesk.networks(TargetDesk.contact(f))))) {
            finished = null;
        }
        if (!(order instanceof AimSpec.Salvo salvo)) {
            return;
        }
        if (handoff != null) {
            if (!sameSeat(screen, f) || f.lock != LockState.LOCKED || !freshAnalysis(f, salvo)
                    || !handoff.expected().sameCells(parts, TargetDesk.networks(TargetDesk.contact(f)))) {
                cease("order_changed");
                return;
            }
            AimSpec seen = TargetDesk.aim(f);
            Report state = handoff.check(seen, ready(f), f.nowMs);
            if (state == Report.EXPIRED) {
                cease("order_changed");
                return;
            }
            if (state == Report.WAIT) {
                if (salvo.equals(seen)) {
                    handoff = handoff.acknowledged();
                }
                return;
            }
            handoff = null;
        }
        if (!sameOrder(screen, f, salvo)) {
            cease("order_changed");
            return;
        }
        if (disableComplete(salvo, outOfFight(f))) {
            cease("cant_fight_now");
            return;
        }
        var networks = TargetDesk.networks(TargetDesk.contact(f));
        var progress = progress(salvo, parts, networks);
        int left = progress.left();
        if (left == 0 && armed != null && freshAnalysis(f, salvo) && armed.confirmed(parts, networks)) {
            var confirmed = armed;
            cease("picks_offline");
            finished = confirmed;
            return;
        }
        if (f.lock != LockState.LOCKED) {
            cease("lock_changed");
            return;
        }
        Report report = freshness(f.reportHeldTicks);
        if (salvo.mapVersion() != 0 && salvo.mapVersion() != TargetDesk.version(f)
                || report == Report.EXPIRED || f.science.flatMap(r -> r.solution())
                .filter(s -> s.contact().equals(f.designated.token()) && !s.staleSubsystem()
                        && s.tier() == ScanTier.DEEP).isEmpty()) {
            cease("scan_expired");
            return;
        }
        if (report == Report.WAIT) {
            return;
        }
        if (left == 0) {
            // A disabled component may still be a valid DESTROY target. Only an explicit
            // fire order may send one more salvo. Zero health cannot confirm structural removal.
            if (armed == null && canFinish(salvo, progress) && freshAnalysis(f, salvo) && ready(f)) {
                hold();
                screen.send(TacticalBankButtons.FIRE_ALL_BEARING);
                return;
            }
            cease("no_live_parts");
            return;
        }
        if (waiting) {
            if (latest(f) == sequence) {
                if (f.nowMs - requested > 2000) {
                    cease("no_answer");
                }
                return;
            }
            waiting = false;
            var result = FireResultClientState.salvo(ship).orElse(null);
            if (result != null && cycling(result)) {
                observeBanks(result);
                readiness = f.readiness.orElse(null);
                next = f.nowMs + 250;
                return;
            }
            if (result == null || result.refused().isPresent() || result.total(SalvoCount.FIRED) == 0) {
                cease("bank_held");
                return;
            }
            observeBanks(result);
        }
        if (f.nowMs < next || !ready(f) || f.readiness.orElse(null) == readiness) {
            return;
        }
        sequence = latest(f);
        if (armed == null && !salvo.whole()) {
            armed = Picks.capture(salvo, parts, networks);
        }
        readiness = f.readiness.orElse(null);
        requested = f.nowMs;
        waiting = true;
        next = requested + (salvo.whole() && !salvo.destroy() ? 170 : Math.max(70, Math.round(170 - .8 * left)));
        screen.send(TacticalBankButtons.FIRE_ALL_BEARING);
    }

    private boolean sameOrder(TacticalHoloScreen screen, TacticalHoloFrame f, AimSpec.Salvo salvo) {
        return sameSeat(screen, f) && salvo.equals(TargetDesk.aim(f));
    }

    private boolean sameSeat(TacticalHoloScreen screen, TacticalHoloFrame f) {
        return screen.bound() && f.seatDesignates() && !f.foreignTarget && f.designated.token().value() == token
                && f.ship.orElse(-1L) == ship;
    }

    static boolean canFinish(AimSpec.Salvo salvo, Progress progress) {
        return !salvo.whole() && salvo.destroy() && progress.total() > 0 && progress.down() == progress.total();
    }

    private boolean freshAnalysis(TacticalHoloFrame f, AimSpec.Salvo salvo) {
        var report = TargetDesk.contact(f);
        return report != null && report.tier() == ScanTier.DEEP && freshness(f.reportHeldTicks) == Report.CURRENT
                && (salvo.mapVersion() == 0 || salvo.mapVersion() == TargetDesk.version(f))
                && f.science.flatMap(r -> r.solution()).filter(s -> s.contact().equals(f.designated.token())
                        && s.tier() == ScanTier.DEEP).isPresent()
                && TacticalReveal.current(token, report.token().value(), report.state(), report.ageTicks(),
                        f.reportHeldTicks);
    }
}
