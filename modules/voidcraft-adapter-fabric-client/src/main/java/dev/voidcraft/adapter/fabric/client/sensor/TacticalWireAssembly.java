package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.contract.sensor.TacticalWirePage;
import java.util.ArrayList;
import java.util.List;

/** Only a complete map is drawn. The seat must still authorize all labels on every draw. */
final class TacticalWireAssembly {
    private final ArrayList<TacticalWirePage.Run> staging = new ArrayList<>();
    private List<TacticalWirePage.Run> visible = List.of();
    private int drawnLabels, pendingLabels;
    private TacticalWirePage last;

    void clear() {
        last = null;
        drawnLabels = pendingLabels = 0;
        staging.clear();
        visible = List.of();
    }

    void accept(TacticalWirePage next) {
        boolean same = last != null && last.token().equals(next.token()) && last.revision() == next.revision();
        if (next.part() == 0) {
            if (!same) {
                clear();
            }
            pendingLabels = 0;
            staging.clear();
        } else if (!same || last.count() != next.count() || next.part() != last.part() + 1) {
            clear();
            return;
        }
        last = next;
        for (var run : next.runs()) {
            pendingLabels |= 1 << run.label();
        }
        staging.addAll(next.runs());
        if (next.part() + 1 == next.count()) {
            visible = List.copyOf(staging);
            drawnLabels = pendingLabels;
            staging.clear();
        }
    }

    int labels() {
        return drawnLabels | pendingLabels;
    }

    TacticalWirePage last() {
        return last;
    }

    List<TacticalWirePage.Run> runs() {
        return visible;
    }
}
