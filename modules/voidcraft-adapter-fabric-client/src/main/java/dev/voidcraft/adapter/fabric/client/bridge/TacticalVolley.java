package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.List;

/** FIRE arms this order on this contact only. Every discharge still needs a new server acknowledgement. */
final class TacticalVolley {
    private long token, ship, sequence, next, requested, started;
    private AimSpec order;
    private Object readiness;
    private boolean waiting;

    boolean active() {
        return order != null;
    }

    long started() {
        return started;
    }

    void hold() {
        order = null;
        waiting = false;
        readiness = null;
    }

    private static long latest(TacticalHoloFrame f) {
        return f.ship.flatMap(FireResultClientState::salvo).map(result -> result.sequence()).orElse(-1L);
    }

    boolean ready(TacticalHoloFrame f) {
        return f.seatDesignates() && !f.foreignTarget && f.lock == LockState.LOCKED && f.ship.isPresent()
                && f.reportHeldTicks <= 20 && f.banks.fireAllBearing().enabled()
                && f.readiness.filter(r -> r.targetKnown() && r.banks().stream().anyMatch(b -> b.readyBearing() > 0))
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
                || f.ship.orElse(-1L) != ship || f.lock != LockState.LOCKED || f.reportHeldTicks > 20
                || !order.equals(TargetDesk.aim(f)) || f.science.flatMap(r -> r.solution())
                        .filter(s -> s.contact().equals(f.designated.token()) && !s.staleSubsystem()
                                && s.tier() == ScanTier.DEEP).isEmpty()) {
            hold();
            return;
        }
        int network = 0;
        for (var bus : TargetDesk.networks(TargetDesk.contact(f))) {
            if (bus.index() == salvo.networkIndex() && bus.version() == salvo.networkVersion()) {
                network = bus.members();
            }
        }
        int left = 0;
        for (var part : parts) {
            if (part.hp() > 0 && (salvo.matches(part.index(), part.type()) || (network & 1 << part.index()) != 0)) {
                left++;
            }
        }
        if (left == 0) {
            hold();
            return;
        }
        if (waiting) {
            if (latest(f) == sequence) {
                if (f.nowMs - requested > 2000) {
                    hold();
                }
                return;
            }
            waiting = false;
            if (f.ship.flatMap(FireResultClientState::salvo).filter(s -> s.refused().isPresent()).isPresent()) {
                hold();
                return;
            }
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
