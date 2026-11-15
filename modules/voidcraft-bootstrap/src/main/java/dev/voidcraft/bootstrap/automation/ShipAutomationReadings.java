package dev.voidcraft.bootstrap.automation;

import dev.voidcraft.application.automation.AutomationReadings;
import dev.voidcraft.application.automation.AutomationSnapshot;
import dev.voidcraft.application.automation.EngageAllAutomation;
import dev.voidcraft.application.automation.ReturnFireAutomation;
import dev.voidcraft.bootstrap.bridge.BridgeStatusSourceImpl;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0147's readings, composed from the systems' own published views: alerts, condition, combat status, shields,
 * the Helm, ENGAGE ALL, return fire, compartments, reactors and the IFF attack memory. Each is last tick's committed
 * state; nothing here scans a hull. The attack memory is read once a tick for every ship together, and the picker's
 * cell lists are kept for five seconds.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipAutomationReadings implements AutomationReadings {

    /** One standard atmosphere, in pascals: what "100 %" pressure means. */
    public static final double STANDARD_PRESSURE_PASCALS = 101_325.0;
    /** How long a picker's cell list is kept before it is read again: presentation only, never a rule's input. */
    public static final long CELL_LIST_NANOS = 5_000_000_000L;
    /** How far back the attack memory is read each tick. */
    public static final int ATTACK_WINDOW_TICKS = 400;

    private final Sources sources;
    private final Map<ShipKey, Long> lastHit = new HashMap<>();
    private final Map<CellListKey, CellList> cellLists = new HashMap<>();
    private long hitsReadAt = Long.MIN_VALUE;

    /**
     * Where each reading comes from.
     *
     * @param alerts the ship alert book
     * @param conditions the one ship condition
     * @param combat authoritative combat status
     * @param shields the shield banks
     * @param atmosphere compartment gas
     * @param reactors reactor thermal state
     * @param helm the Helm and its autopilot
     * @param engageAll ENGAGE ALL
     * @param returnFire return fire
     * @param attacks the IFF attack memory
     * @param registry the component registry
     * @param consoles the consoles' own reactor and array ordering
     */
    public record Sources(
            ShipAlertSystem alerts,
            ShipConditionSystem conditions,
            ShipCombatStatusSystem combat,
            ShieldSystem shields,
            CompartmentAtmosphereSystem atmosphere,
            ReactorThermalSystem reactors,
            HelmSystem helm,
            EngageAllAutomation engageAll,
            ReturnFireAutomation returnFire,
            IffAssessor attacks,
            ComponentRegistry registry,
            BridgeStatusSourceImpl consoles) {

        public Sources {
            Objects.requireNonNull(alerts, "alerts");
            Objects.requireNonNull(conditions, "conditions");
            Objects.requireNonNull(combat, "combat");
            Objects.requireNonNull(shields, "shields");
            Objects.requireNonNull(atmosphere, "atmosphere");
            Objects.requireNonNull(reactors, "reactors");
            Objects.requireNonNull(helm, "helm");
            Objects.requireNonNull(engageAll, "engageAll");
            Objects.requireNonNull(returnFire, "returnFire");
            Objects.requireNonNull(attacks, "attacks");
            Objects.requireNonNull(registry, "registry");
            Objects.requireNonNull(consoles, "consoles");
        }
    }

    /**
     * @param sources where each reading comes from
     */
    public ShipAutomationReadings(Sources sources) {
        this.sources = Objects.requireNonNull(sources, "sources");
    }

    @Override
    public AutomationSnapshot read(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        readHits(tick);
        Map<ShipAlertKind, Long> alerts = new EnumMap<>(ShipAlertKind.class);
        for (ShipAlert alert : sources.alerts().view(ship, tick).alerts()) {
            alerts.merge(alert.kind(), alert.lastRaisedTick(), Math::max);
        }
        boolean raised = false;
        int collapsed = 0;
        double lowest = 1.0;
        var bank = sources.shields().snapshot(ship);
        if (bank.isAvailable()) {
            ShieldBankSnapshot snapshot = bank.orElseThrow();
            for (ShieldRegionState region : snapshot.regionList()) {
                if (!region.enabled()) {
                    continue;
                }
                if (region.collapsed()) {
                    collapsed++;
                }
                if (region.capacity() > 0.0) {
                    raised = true;
                    lowest = Math.min(lowest, region.collapsed() ? 0.0 : region.charge() / region.capacity());
                }
            }
        }
        boolean breached = false;
        double pressure = 1.0;
        double oxygen = 1.0;
        for (CompartmentAtmosphereStatus room : sources.atmosphere().statuses(ship).values()) {
            breached |= room.breached();
            pressure = Math.min(pressure, room.pressurePascals() / STANDARD_PRESSURE_PASCALS);
            oxygen = Math.min(oxygen, room.oxygenFraction());
        }
        ThermalAlarmLevel alarm = ThermalAlarmLevel.NOMINAL;
        Optional<dev.voidcraft.model.power.ReactorThermalView> thermal = sources.reactors().last(ship);
        if (thermal.isPresent()) {
            for (ReactorStatus reactor : thermal.orElseThrow().reactors().values()) {
                if (reactor.alarmLevel().ordinal() > alarm.ordinal()) {
                    alarm = reactor.alarmLevel();
                }
            }
        }
        return new AutomationSnapshot(
                alerts,
                sources.conditions().level(ship),
                sources.combat().status(ship),
                raised,
                collapsed,
                percent(raised ? lowest : 1.0),
                sources.helm().autopilotOf(ship).mode(),
                sources.engageAll().view(ship).phase().active(),
                sources.returnFire().answering(ship),
                breached,
                percent(pressure),
                percent(oxygen),
                alarm,
                Math.max(0, Math.min(100, sources.helm().throttleOf(ship).permille() / 10)),
                lastHit.getOrDefault(ship, Long.MIN_VALUE));
    }

    private void readHits(TickStamp tick) {
        if (hitsReadAt == tick.tick()) {
            return;
        }
        hitsReadAt = tick.tick();
        for (IffAssessor.Attack attack : sources.attacks().attacksSince(tick.tick() - ATTACK_WINDOW_TICKS)) {
            lastHit.merge(attack.victim(), attack.tick(), Math::max);
        }
        lastHit.values().removeIf(hit -> hit < tick.tick() - 20L * 60L * 20L);
    }

    @Override
    public List<ComponentKey> reactors(ShipKey ship) {
        return sources.consoles().reactorComponentKeys(ship).stream().map(ComponentKey::new).toList();
    }

    @Override
    public List<ComponentKey> sensorArrays(ShipKey ship) {
        return sources.consoles().sensorArrayComponentKeys(ship).stream().map(ComponentKey::new).toList();
    }

    @Override
    public Optional<ComponentKey> componentAt(ShipKey ship, BlockCell cell, AutomationActionKind kind) {
        Optional<ComponentTypeId> type = typeOf(kind);
        if (type.isEmpty()) {
            return Optional.empty();
        }
        ComponentResult<List<ComponentRecord>> found = sources.registry().inRegion(ship, BlockRegion.of(cell));
        if (!found.isAvailable()) {
            return Optional.empty();
        }
        return found.orElseThrow().stream().filter(record -> record.typeId().equals(type.orElseThrow()))
                .map(ComponentRecord::key).findFirst();
    }

    @Override
    public List<BlockCell> cellsOf(ShipKey ship, AutomationActionKind kind, int limit) {
        Optional<ComponentTypeId> type = typeOf(kind);
        if (type.isEmpty() || limit <= 0) {
            return List.of();
        }
        CellListKey key = new CellListKey(ship, kind);
        long now = System.nanoTime();
        CellList cached = cellLists.get(key);
        if (cached != null && now - cached.readAt < CELL_LIST_NANOS && cached.limit >= limit) {
            return cached.cells.subList(0, Math.min(limit, cached.cells.size()));
        }
        List<ComponentRecord> candidates = switch (kind) {
            case DOOR -> sources.registry().byCapability(ship, AtmosphereTypes.DOOR_CONTROLLABLE);
            case AIRLOCK -> sources.registry().byCapability(ship, AtmosphereTypes.AIRLOCK_CONTROL);
            default -> sources.registry().byCapability(ship, PowerTypes.POWER_CONNECTABLE);
        };
        List<BlockCell> cells = new ArrayList<>();
        candidates.stream().filter(record -> record.typeId().equals(type.orElseThrow()))
                .sorted(Comparator.comparingLong(record -> record.key().value()))
                .limit(limit)
                .forEach(record -> cells.add(record.placement().cell()));
        if (cellLists.size() > 512) {
            cellLists.clear();
        }
        cellLists.put(key, new CellList(List.copyOf(cells), now, limit));
        return List.copyOf(cells);
    }

    private static Optional<ComponentTypeId> typeOf(AutomationActionKind kind) {
        return switch (kind) {
            case BREAKER -> Optional.of(PowerTypes.BREAKER);
            case DOOR -> Optional.of(AtmosphereTypes.DOOR);
            case AIRLOCK -> Optional.of(AtmosphereTypes.AIRLOCK_CONTROLLER);
            default -> Optional.empty();
        };
    }

    private static int percent(double fraction) {
        return (int) Math.max(0, Math.min(100, Math.round(fraction * 100.0)));
    }

    private record CellListKey(ShipKey ship, AutomationActionKind kind) {
    }

    private record CellList(List<BlockCell> cells, long readAt, int limit) {
    }
}
