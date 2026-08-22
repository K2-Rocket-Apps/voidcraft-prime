package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponPowerHeatMath;
import dev.voidcraft.model.weapon.WeaponTickResult;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Authoritative Issue #25 weapon power/heat behavior: P3 declares each operational mount's charge
 * demand as a same-tick transient reservation, and P6 advances capacitor/heat/cooldown from the
 * served share. Mirrors {@code ShieldPowerSystem}'s P3/P5 split.
 */
@CalledOn(ThreadRole.GAME)
public final class WeaponSystem {

    private final ComponentRegistry components;
    private final PowerAllocationSystem allocation;

    public WeaponSystem(ComponentRegistry components, PowerAllocationSystem allocation) {
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
    }

    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            WeaponExtension extension = extensionOf(record);
            int demand = WeaponPowerHeatMath.demand(extension.state(), tuningFor(extension));
            if (demand > 0) {
                allocation.reserveTransient(ship, record.key(), demand);
            }
        }
    }

    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Optional<PowerAllocationView> view = allocation.last(ship.ship());
        int damageBudgetRemaining = -1;
        for (ComponentRecord record : operationalMounts(ship.ship())) {
            WeaponExtension extension = extensionOf(record);
            WeaponTuning tuning = tuningFor(extension);
            if (damageBudgetRemaining < 0) {
                damageBudgetRemaining = tuning.damageIntentBudgetPerTick();
            }
            int delivered = view.map(PowerAllocationView::attached)
                    .map(attached -> attached.get(record.key()))
                    .map(PowerConsumerShare::served)
                    .orElse(0);
            WeaponTickResult result = WeaponPowerHeatMath.chargeTick(extension.state(), tuning, delivered);
            WeaponExtension nextExtension = extension.withState(result.next());
            if (result.damagingTick() && damageBudgetRemaining > 0) {
                damageBudgetRemaining--;
                applyOverheatDamage(ship.ship(), record, nextExtension, tick);
            } else {
                components.update(
                        record.key(), ship.ship(), record.revision(), record.health(), record.operatingState(),
                        Optional.of(nextExtension), ComponentCause.EXPLICIT_MUTATION, tick);
            }
        }
    }

    private void applyOverheatDamage(
            ShipKey ship, ComponentRecord record, WeaponExtension nextExtension, TickStamp tick) {
        ComponentHealth before = record.health();
        int nextCurrent = Math.max(0, before.current() - 1);
        ComponentHealth nextHealth = before.withCurrent(nextCurrent);
        ComponentOperatingState nextState = nextHealth.isIntact()
                ? ComponentOperatingState.DEGRADED
                : ComponentOperatingState.DESTROYED;
        components.update(
                record.key(), ship, record.revision(), nextHealth, nextState,
                Optional.of(nextExtension), ComponentCause.DAMAGE, tick);
    }

    private List<ComponentRecord> operationalMounts(ShipKey ship) {
        List<ComponentRecord> mounts = new ArrayList<>();
        for (ComponentRecord record : components.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
            if (record.operatingState() == ComponentOperatingState.OPERATIONAL
                    || record.operatingState() == ComponentOperatingState.DEGRADED) {
                mounts.add(record);
            }
        }
        return mounts;
    }

    private static WeaponExtension extensionOf(ComponentRecord record) {
        return (WeaponExtension) record.extension().orElseThrow(
                () -> new IllegalStateException("weapon mount " + record.key() + " has no extension"));
    }

    private static WeaponTuning tuningFor(WeaponExtension extension) {
        return switch (extension.kind()) {
            case BEAM -> WeaponTuning.beamDefaults();
            case SPINAL -> WeaponTuning.spinalDefaults();
        };
    }
}
