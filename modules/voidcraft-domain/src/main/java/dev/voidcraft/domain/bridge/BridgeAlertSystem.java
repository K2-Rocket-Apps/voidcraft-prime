package dev.voidcraft.domain.bridge;

import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.domain.hazard.HazardViewSource;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.hazard.HazardState;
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
import java.util.function.Function;

/**
 * Derives one ship's bridge alert view from already-committed reactor, thermal, Issue #22 shield
 * power, and Issue #30 decompression state.
 *
 * <p>This is a pure read: it consumes {@link ReactorThermalSystem#last} and, when supplied,
 * {@link ShieldPowerSystem#last} — the same committed views
 * {@link dev.voidcraft.diagnostics.power.ReactorInspector}, {@code ReactorProjector}, and
 * {@code ShieldPowerProjector} already read — and never steps either system or invents a
 * condition. Four causal sources exist because four real systems can currently cause one:
 * {@link ThermalAlarmLevel} (heat/coolant), non-running reactor mode (power loss independent of
 * any impact), an overloaded conduit network, and a shield region's non-nominal
 * {@link ShieldAlarmCause}, and authoritative decompression sources. Tactical target locks,
 * Science, and generic hull-damage sources do not appear here because no real system yet causes
 * them.
 */
@CalledOn(ThreadRole.GAME)
public final class BridgeAlertSystem {

    private final ReactorThermalSystem reactors;
    private final Optional<ShieldPowerSystem> shields;
    private final Optional<DecompressionViewSource> decompression;
    private final Optional<HazardViewSource> hazards;
    private final Optional<Function<ShipKey, AlertLevel>> condition;

    /**
     * @param reactors the authoritative reactor/thermal system
     */
    public BridgeAlertSystem(ReactorThermalSystem reactors) {
        this(reactors, Optional.empty(), Optional.empty(), Optional.empty());
    }

    /**
     * @param reactors the authoritative reactor/thermal system
     * @param shields the authoritative shield power system, empty when a ship has none wired
     */
    public BridgeAlertSystem(ReactorThermalSystem reactors, Optional<ShieldPowerSystem> shields) {
        this(reactors, shields, Optional.empty(), Optional.empty());
    }

    /** Includes Issue #30's localized atmosphere alerts. */
    public BridgeAlertSystem(
            ReactorThermalSystem reactors,
            Optional<ShieldPowerSystem> shields,
            Optional<? extends DecompressionViewSource> decompression) {
        this(reactors, shields, decompression, Optional.empty());
    }

    /** Includes Issue #30 atmosphere and Issue #32 hazard outcomes. */
    public BridgeAlertSystem(
            ReactorThermalSystem reactors,
            Optional<ShieldPowerSystem> shields,
            Optional<? extends DecompressionViewSource> decompression,
            Optional<? extends HazardViewSource> hazards) {
        this.reactors = Objects.requireNonNull(reactors, "reactors");
        this.shields = Objects.requireNonNull(shields, "shields");
        this.decompression = Objects.requireNonNull(decompression, "decompression").map(value -> value);
        this.hazards = Objects.requireNonNull(hazards, "hazards").map(value -> value);
        this.condition = Optional.empty();
    }

    private BridgeAlertSystem(BridgeAlertSystem entries, Function<ShipKey, AlertLevel> condition) {
        this.reactors = entries.reactors;
        this.shields = entries.shields;
        this.decompression = entries.decompression;
        this.hazards = entries.hazards;
        this.condition = Optional.of(condition);
    }

    /**
     * The same entries with ADR-0068's ship condition as the ship level.
     *
     * <p>Issue #19's entries name reactors, networks, shield regions, pressure paths and fires. A ship
     * whose weapons, sensors or hull are gone has none of those in alarm and was shown
     * {@code NOMINAL}; the ship condition is the one derivation that knows about all of it, so it is
     * the level every surface fed by this view — the bridge readout, the console lights and the
     * console arrays — shows. The entries themselves, and who may see which, are unchanged.
     *
     * @param condition each ship's condition level
     * @return a view source whose ship level is the condition, never below its own worst entry
     */
    public BridgeAlertSystem withConditionLevel(Function<ShipKey, AlertLevel> condition) {
        return new BridgeAlertSystem(this, Objects.requireNonNull(condition, "condition"));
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
        decompression.flatMap(active -> active.last(ship)).ifPresent(view -> {
            for (DecompressionSource source : view.sources()) {
                alerts.add(new BridgeAlert(
                        decompressionLevel(source.severity()),
                        AlertSource.ATMOSPHERE,
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.of(source.connection()),
                        "voidcraft:atmosphere.decompression."
                                + source.kind().name().toLowerCase(Locale.ROOT)));
            }
        });
        hazards.flatMap(active -> active.last(ship)).ifPresent(view -> {
            for (HazardState hazard : view.hazards()) {
                alerts.add(new BridgeAlert(
                        hazardLevel(hazard.severity()),
                        AlertSource.HAZARD,
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.of(hazard.cell()),
                        "voidcraft:hazard." + hazard.kind().name().toLowerCase(Locale.ROOT)));
            }
        });
        AlertLevel conditionLevel = condition.map(level -> level.apply(ship)).orElse(AlertLevel.NOMINAL);
        if (alerts.isEmpty()) {
            return conditionLevel == AlertLevel.NOMINAL
                    ? BridgeAlertView.nominal()
                    : new BridgeAlertView(conditionLevel, List.of());
        }
        alerts.sort(Comparator.comparingInt((BridgeAlert alert) -> alert.level().ordinal()).reversed());
        AlertLevel shipLevel = alerts.get(0).level().compareTo(conditionLevel) >= 0
                ? alerts.get(0).level()
                : conditionLevel;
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

    private static AlertLevel decompressionLevel(double severity) {
        if (severity >= 0.7) {
            return AlertLevel.CRITICAL;
        }
        if (severity >= 0.25) {
            return AlertLevel.WARNING;
        }
        return AlertLevel.CAUTION;
    }

    private static AlertLevel hazardLevel(double severity) {
        if (severity >= 0.8) {
            return AlertLevel.CRITICAL;
        }
        if (severity >= 0.4) {
            return AlertLevel.WARNING;
        }
        return AlertLevel.CAUTION;
    }
}
