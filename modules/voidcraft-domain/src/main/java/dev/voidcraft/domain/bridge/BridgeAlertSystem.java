package dev.voidcraft.domain.bridge;

import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldAlarmCause;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegion;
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
 * Derives one ship's bridge alert view from already-committed reactor, thermal, and Issue #22
 * shield power state.
 *
 * <p>This is a pure read: it consumes {@link ReactorThermalSystem#last} and, when supplied,
 * {@link ShieldPowerSystem#last} — the same committed views
 * {@link dev.voidcraft.diagnostics.power.ReactorInspector}, {@code ReactorProjector}, and
 * {@code ShieldPowerProjector} already read — and never steps either system or invents a
 * condition. Four causal sources exist because four real systems can currently cause one:
 * {@link ThermalAlarmLevel} (heat/coolant), non-running reactor mode (power loss independent of
 * any impact), an overloaded conduit network, and a shield region's non-nominal
 * {@link ShieldAlarmCause}. Tactical target locks, Science, and hull-damage sources do not appear
 * here because no real system yet causes them.
 */
@CalledOn(ThreadRole.GAME)
public final class BridgeAlertSystem {

    private final ReactorThermalSystem reactors;
    private final Optional<ShieldPowerSystem> shields;

    /**
     * @param reactors the authoritative reactor/thermal system
     */
    public BridgeAlertSystem(ReactorThermalSystem reactors) {
        this(reactors, Optional.empty());
    }

    /**
     * @param reactors the authoritative reactor/thermal system
     * @param shields the authoritative shield power system, empty when a ship has none wired
     */
    public BridgeAlertSystem(ReactorThermalSystem reactors, Optional<ShieldPowerSystem> shields) {
        this.reactors = Objects.requireNonNull(reactors, "reactors");
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    /**
     * The current bridge alert view for one ship.
     *
     * @param ship the ship
     * @return a nominal view when the ship has never been stepped
     */
    public BridgeAlertView view(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<BridgeAlert> alerts = new ArrayList<>();
        reactors.last(ship).ifPresent(view -> {
            for (ReactorStatus status : view.reactors().values()) {
                if (status.alarmLevel() != ThermalAlarmLevel.NOMINAL) {
                    alerts.add(new BridgeAlert(
                            thermalToAlert(status.alarmLevel()),
                            AlertSource.THERMAL,
                            Optional.of(status.node()),
                            Optional.empty(),
                            Optional.empty(),
                            "voidcraft:thermal."
                                    + status.alarmCause().name().toLowerCase(Locale.ROOT)));
                }
                if (!producing(status.state().mode())) {
                    alerts.add(new BridgeAlert(
                            AlertLevel.CAUTION,
                            AlertSource.POWER,
                            Optional.of(status.node()),
                            Optional.empty(),
                            Optional.empty(),
                            "voidcraft:power.offline."
                                    + status.state().mode().name().toLowerCase(Locale.ROOT)));
                }
            }
            for (NetworkLoadStatus network : view.networks().values()) {
                if (network.overloaded()) {
                    alerts.add(new BridgeAlert(
                            AlertLevel.WARNING,
                            AlertSource.NETWORK_OVERLOAD,
                            Optional.empty(),
                            Optional.of(network.network()),
                            Optional.empty(),
                            "voidcraft:power.network_overload"));
                }
            }
        });
        shields.flatMap(active -> active.last(ship)).ifPresent(shieldView ->
                addShieldAlerts(shieldView, alerts));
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

    private static void addShieldAlerts(ShieldPowerView view, List<BridgeAlert> alerts) {
        for (ShieldRegion region : ShieldRegion.values()) {
            Optional<ShieldQuadrantStatus> status = view.region(region);
            if (status.isEmpty() || status.get().alarmLevel() == ThermalAlarmLevel.NOMINAL) {
                continue;
            }
            alerts.add(new BridgeAlert(
                    thermalToAlert(status.get().alarmLevel()),
                    AlertSource.SHIELDS,
                    Optional.empty(),
                    Optional.empty(),
                    Optional.of(region),
                    "voidcraft:shields." + causeKey(status.get())));
        }
    }

    private static String causeKey(ShieldQuadrantStatus status) {
        if (status.state().collapsed()) {
            return "collapse";
        }
        if (status.state().tripTicksRemaining() > 0) {
            return "trip";
        }
        return status.alarmCause().name().toLowerCase(Locale.ROOT);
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
