package dev.voidcraft.diagnostics.power;

import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Bounded diagnostic inspection of one ship's reactor, thermal, and overload state.
 *
 * <p>This is the surface that answers "why did the power fail?": each reactor's mode, ramped
 * versus requested output, heat against its thresholds, coolant, cooling damage, and the
 * dominant alarm cause; each network's load against its carrying rating and the highest breaker
 * stress. Lines derive from the retained authoritative view — never a fresh traversal — and are
 * capped so a mega-ship cannot turn one inspection into an unbounded payload. Server-side
 * developer surface; no ordinary client projection contains it (ADR-0017 D7).
 */
@CalledOn(ThreadRole.GAME)
public final class ReactorInspector {

    /** The most reactor and network lines one inspection returns. */
    public static final int DEFAULT_LINE_LIMIT = 64;

    private final ReactorThermalSystem system;
    private final int lineLimit;

    /**
     * @param system the authoritative reactor system
     */
    public ReactorInspector(ReactorThermalSystem system) {
        this(system, DEFAULT_LINE_LIMIT);
    }

    /**
     * @param system the authoritative reactor system
     * @param lineLimit the most reactor and network lines one inspection returns; positive
     */
    public ReactorInspector(ReactorThermalSystem system, int lineLimit) {
        this.system = Objects.requireNonNull(system, "system");
        if (lineLimit < 1) {
            throw new IllegalArgumentException("line limit must be positive, got " + lineLimit);
        }
        this.lineLimit = lineLimit;
    }

    /**
     * Diagnostic lines for one ship's reactor and overload state.
     *
     * @param ship the ship
     * @return bounded phrases, empty when the ship has never been stepped
     */
    public List<String> inspect(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        var lastView = system.last(ship);
        if (lastView.isEmpty()) {
            return List.of();
        }
        ReactorThermalView view = lastView.get();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT,
                "reactors=%d worstAlarm=%s queuedTrips=%d",
                view.reactors().size(), view.worstAlarm(), view.queuedTripCount()));
        for (ReactorStatus status : view.reactors().values()) {
            if (lines.size() >= lineLimit) {
                return List.copyOf(lines);
            }
            lines.add(String.format(Locale.ROOT,
                    "%s mode=%s ceiling=%dW requested=%dW utilized=%dW heat=%d(+%d/-%d/-%d) "
                            + "coolant=%d coolingDamage=%d‰ alarm=%s cause=%s",
                    status.node(),
                    status.state().mode(),
                    status.state().ceilingWatts(),
                    status.requestedWatts(),
                    status.utilizedWatts(),
                    status.state().heat(),
                    status.heatIn(),
                    status.heatRemoved(),
                    status.heatFlushed(),
                    status.state().coolant(),
                    status.state().coolingDamagePermille(),
                    status.alarmLevel(),
                    status.alarmCause()));
        }
        for (NetworkLoadStatus network : view.networks().values()) {
            if (lines.size() >= lineLimit) {
                return List.copyOf(lines);
            }
            lines.add(String.format(Locale.ROOT,
                    "%s load=%dW rating=%dW %s maxBreakerStress=%d",
                    network.network(),
                    network.loadWatts(),
                    network.ratingWatts(),
                    network.evaluated()
                            ? (network.overloaded() ? "OVERLOADED" : "ok")
                            : "exempt",
                    network.maxBreakerStress()));
        }
        return List.copyOf(lines);
    }
}
