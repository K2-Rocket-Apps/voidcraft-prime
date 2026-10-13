package dev.voidcraft.adapter.fabric.client.seat;

import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.firecontrol.BankFamily;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What the seat's trigger fires (ADR-0125 D6): everything that bears, every phaser, or one bank the ship actually
 * carries. Each is an existing Tactical console key; the list is read from the seat's own readiness report, so it
 * names only what this ship has.
 */
public final class SeatFireGroups {

    private SeatFireGroups() {
    }

    /**
     * One choice for the trigger.
     *
     * @param label what the canopy calls it
     * @param button the Tactical console key it presses
     */
    public record Group(String label, int button) {
    }

    /**
     * @param report the seat's readiness report, empty before the first arrives
     * @return the trigger's choices, always starting with everything that bears
     */
    public static List<Group> of(Optional<TacticalReadinessProjection> report) {
        List<Group> groups = new ArrayList<>();
        groups.add(new Group("ALL BEARING", TacticalBankButtons.FIRE_ALL_BEARING));
        report.ifPresent(readiness -> {
            boolean phasers = false;
            for (BankReadiness bank : readiness.banks()) {
                if (bank.mounts() == 0 || bank.bank().family() == BankFamily.LAUNCHER) {
                    continue;
                }
                phasers |= bank.bank().family() == BankFamily.PHASER;
                groups.add(new Group(bank.bank().family().name() + " " + bank.bank().sector().name(),
                        TacticalBankButtons.bank(bank.bank())));
            }
            if (phasers) {
                groups.add(1, new Group("PHASERS", TacticalBankButtons.PHASERS));
            }
        });
        return groups;
    }
}
