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

    // Match TargetSolutionService.networkEntries on both the primary mask and the detailed survey.
    static Progress progress(AimSpec.Salvo salvo, List<TargetDesk.Part> parts, List<PowerNetworkReading> networks) {
        PowerNetworkReading network = null;
        if (salvo != null && salvo.networkIndex() != 0) {
            for (var bus : networks) {
                if (bus.index() == salvo.networkIndex() && bus.version() == salvo.networkVersion()) {
                    network = bus;
                    break;
                }
            }
            if (network == null) {
                return new Progress(0, 0, 0);
            }
        }
        int total = 0, down = 0, left = 0;
        for (var part : parts) {
            boolean selected = network == null ? part.picked(salvo) : part.on(network)
                    && (part.type() == SubsystemClass.POWER_PLANT || part.type() == SubsystemClass.POWER_STORAGE
                    || salvo.destroy() && part.type() == SubsystemClass.POWER);
            if (selected) {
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
        if (!(order instanceof AimSpec.Salvo salvo)) {
            return;
        }
        if (!screen.bound() || !f.seatDesignates() || f.foreignTarget || f.designated.token().value() != token
                || f.ship.orElse(-1L) != ship || !order.equals(TargetDesk.aim(f))) {
            cease("order_changed");
            return;
        }
        if (disableComplete(salvo, outOfFight(f))) {
            cease("cant_fight_now");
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
        int left = progress(salvo, parts, TargetDesk.networks(TargetDesk.contact(f))).left();
        if (left == 0) {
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
        readiness = f.readiness.orElse(null);
        requested = f.nowMs;
        waiting = true;
        next = requested + (salvo.whole() && !salvo.destroy() ? 170 : Math.max(70, Math.round(170 - .8 * left)));
        screen.send(TacticalBankButtons.FIRE_ALL_BEARING);
    }
}
