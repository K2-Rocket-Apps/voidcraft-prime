package dev.voidcraft.domain.bridge;

import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Derives one ship's bridge alert view from already-committed reactor and thermal state.
 *
 * <p>This is a pure read: it consumes {@link ReactorThermalSystem#last} — the same committed view
 * {@link dev.voidcraft.diagnostics.power.ReactorInspector} and {@code ReactorProjector} already
 * read — and never steps the system or invents a condition. Three causal sources exist because
 * three real systems can currently cause one: {@link ThermalAlarmLevel} (heat/coolant),
 * non-running reactor mode (power loss independent of any impact), and an overloaded conduit
 * network. Tactical, Science, and hull-damage sources do not appear here because Issue #19 builds
 * no fabricated state to feed them.
 */
@CalledOn(ThreadRole.GAME)
public final class BridgeAlertSystem {

    private final ReactorThermalSystem reactors;

    /**
     * @param reactors the authoritative reactor/thermal system
     */
    public BridgeAlertSystem(ReactorThermalSystem reactors) {
        this.reactors = Objects.requireNonNull(reactors, "reactors");
    }

    /**
     * The current bridge alert view for one ship.
     *
     * @param ship the ship
     * @return a nominal view when the ship has never been stepped
     */
    public BridgeAlertView view(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Optional<ReactorThermalView> last = reactors.last(ship);
        if (last.isEmpty()) {
            return BridgeAlertView.nominal();
        }
        ReactorThermalView view = last.get();
        List<BridgeAlert> alerts = new ArrayList<>();
        for (ReactorStatus status : view.reactors().values()) {
            if (status.alarmLevel() != ThermalAlarmLevel.NOMINAL) {
                alerts.add(new BridgeAlert(
                        thermalToAlert(status.alarmLevel()),
                        AlertSource.THERMAL,
                        Optional.of(status.node()),
                        Optional.empty(),
                        "voidcraft:thermal." + status.alarmCause().name().toLowerCase(Locale.ROOT)));
            }
            if (!producing(status.state().mode())) {
                alerts.add(new BridgeAlert(
                        AlertLevel.CAUTION,
                        AlertSource.POWER,
                        Optional.of(status.node()),
                        Optional.empty(),
                        "voidcraft:power.offline." + status.state().mode().name().toLowerCase(Locale.ROOT)));
            }
        }
        for (NetworkLoadStatus network : view.networks().values()) {
            if (network.overloaded()) {
                alerts.add(new BridgeAlert(
                        AlertLevel.WARNING,
                        AlertSource.NETWORK_OVERLOAD,
                        Optional.empty(),
                        Optional.of(network.network()),
                        "voidcraft:power.network_overload"));
            }
        }
        if (alerts.isEmpty()) {
            return BridgeAlertView.nominal();
        }
        alerts.sort(Comparator.comparingInt((BridgeAlert alert) -> alert.level().ordinal()).reversed());
        AlertLevel shipLevel = alerts.get(0).level();
        List<BridgeAlert> bounded = alerts.size() > BridgeAlertView.MAX_ALERTS
                ? List.copyOf(alerts.subList(0, BridgeAlertView.MAX_ALERTS))
                : List.copyOf(alerts);
        return new BridgeAlertView(shipLevel, bounded);
    }

    private static boolean producing(ReactorMode mode) {
        return mode == ReactorMode.RUNNING || mode == ReactorMode.SHUTTING_DOWN;
    }

    private static AlertLevel thermalToAlert(ThermalAlarmLevel level) {
        return switch (level) {
            case NOMINAL -> AlertLevel.NOMINAL;
            case WARNING -> AlertLevel.CAUTION;
            case CRITICAL -> AlertLevel.WARNING;
            case DAMAGING -> AlertLevel.CRITICAL;
        };
    }
}
