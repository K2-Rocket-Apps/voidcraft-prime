package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.List;

/** Presentation of manual fire. Only the button handler can send a weapon command. */
final class TacticalVolley {
    private long token, ship, sequence, started, requested, lastFire = -1;
    private AimSpec.Salvo order;
    private Picks armed, finished;
    private boolean pending, visible;
    private String stop;

    String stoppedBy() {
        return stop;
    }

    boolean tracking() {
        return order != null;
    }

    boolean active() {
        return visible;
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
            if (salvo.whole() || rows.isEmpty()) {
                return false;
            }
            var bus = network(salvo, networks);
            boolean live = false;
            int index = 0;
            for (var part : parts) {
                if (!selected(salvo, bus, part)) {
                    continue;
                }
                if (index >= rows.size() || part.hp() != 0) {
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
            return live && index == rows.size();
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
        armed = finished = null;
        pending = visible = false;
        lastFire = -1;
        stop = null;
    }

    enum Report {
        CURRENT, WAIT, EXPIRED
    }

    static Report freshness(int ticks) {
        return ticks <= 20 ? Report.CURRENT : ticks <= 40 ? Report.WAIT : Report.EXPIRED;
    }

    static boolean firedAfter(long previous, SalvoResult result) {
        return result.sequence() > previous && result.refused().isEmpty() && result.total(SalvoCount.FIRED) > 0;
    }

    void pressed(TacticalHoloFrame f, List<TargetDesk.Part> parts) {
        if (!(TargetDesk.aim(f) instanceof AimSpec.Salvo choice) || !f.seatDesignates()
                || f.foreignTarget || f.ship.isEmpty()) {
            hold();
            return;
        }
        if (order == null || !sameOrder(f, choice) || !order.equals(choice)) {
            hold();
            ship = f.ship.orElseThrow();
            token = f.designated.token().value();
            order = choice;
        }
        sequence = FireResultClientState.salvo(ship).map(SalvoResult::sequence).orElse(-1L);
        requested = f.nowMs;
        pending = true;
        if (armed == null && !order.whole()) {
            armed = Picks.capture(order, parts, TargetDesk.networks(TargetDesk.contact(f)));
        }
    }

    // Read only. Reloads, changed selection, stale data and later hits never issue input.
    void update(TacticalHoloFrame f, List<TargetDesk.Part> parts) {
        if (finished != null && (!sameOrder(f, finished.salvo()) || !freshAnalysis(f, finished.salvo())
                || !finished.confirmed(parts, TargetDesk.networks(TargetDesk.contact(f))))) {
            hold();
        }
        if (order == null) {
            return;
        }
        if (!sameOrder(f, order) || freshness(f.reportHeldTicks) == Report.EXPIRED) {
            hold();
            return;
        }
        if (pending) {
            var result = FireResultClientState.salvo(ship).orElse(null);
            if (result != null && result.sequence() > sequence) {
                pending = false;
                if (firedAfter(sequence, result)) {
                    if (!visible) {
                        started = f.nowMs;
                    }
                    lastFire = f.nowMs;
                }
            } else if (f.nowMs - requested > 2000) {
                pending = false;
            }
        }
        if (lastFire < 0) {
            if (!pending) {
                hold();
            }
            return;
        }
        // The trace can fade while the projectile is still in flight.
        visible = f.nowMs - lastFire < 1200;
        boolean disabled = disableComplete(order, outOfFight(f));
        if (disabled || armed != null && freshAnalysis(f, order)
                && armed.confirmed(parts, TargetDesk.networks(TargetDesk.contact(f)))) {
            var picks = armed;
            hold();
            finished = disabled ? null : picks;
            stop = disabled ? "cant_fight_now" : "picks_offline";
        }
    }

    private boolean sameOrder(TacticalHoloFrame f, AimSpec.Salvo salvo) {
        return f.seatDesignates() && !f.foreignTarget && f.designated.token().value() == token
                && f.ship.orElse(-1L) == ship && salvo.equals(TargetDesk.aim(f));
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
