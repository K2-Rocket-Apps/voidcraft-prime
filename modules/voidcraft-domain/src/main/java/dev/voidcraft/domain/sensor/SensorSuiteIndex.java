package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.sensor.SensorContribution;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Resolves one ship's installed sensor arrays against the state that decides whether they work.
 *
 * <p>The arrays are found through the registry's capability index rather than by scanning the
 * ship's components, so the cost is proportional to installed arrays and not to hull size. Health
 * and operating state come from the live component record and power from the allocation port, so
 * a dish that was shot off or shed this tick stops contributing without anything having to
 * invalidate a cache.
 *
 * <p>The tuning lookup is a constructor parameter rather than a direct call to
 * {@link SensorTypes#tuningOf}, so a test can drive hardware the shipped catalog does not
 * contain — the heat ceiling, for instance, cannot be exercised by any tuning this issue ships,
 * because every one of them is deliberately sustainable.
 *
 * <p>An array whose type the catalog does not know, or whose extension is missing or of the wrong
 * shape, is skipped rather than given a default tuning. A silently defaulted array would be a ship
 * that appears to have a sensor it does not have, which is exactly the kind of phantom capability
 * that makes a bug look like balance.
 */
public final class SensorSuiteIndex {

    private final ComponentRegistry registry;
    private final SensorPowerPort power;
    private final Function<ComponentTypeId, Optional<SensorArrayTuning>> tunings;

    /**
     * @param registry the authoritative component registry
     * @param power whether an array is currently served
     */
    public SensorSuiteIndex(ComponentRegistry registry, SensorPowerPort power) {
        this(registry, power, SensorTypes::tuningOf);
    }

    /**
     * @param registry the authoritative component registry
     * @param power whether an array is currently served
     * @param tunings how an array type's configured capability is looked up
     */
    public SensorSuiteIndex(
            ComponentRegistry registry,
            SensorPowerPort power,
            Function<ComponentTypeId, Optional<SensorArrayTuning>> tunings) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.power = Objects.requireNonNull(power, "power");
        this.tunings = Objects.requireNonNull(tunings, "tunings");
    }

    /**
     * Every installed array on a ship, resolved, in a deterministic order.
     *
     * @param ship the ship
     * @param runtime the live thermal and cadence state
     * @return the contributions, ordered by component key
     */
    public List<SensorContribution> contributionsOf(ShipKey ship, SensorArrayRuntime runtime) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(runtime, "runtime");
        List<ComponentRecord> arrays =
                new ArrayList<>(registry.byCapability(ship, SensorTypes.SENSOR_ARRAY));
        arrays.sort(Comparator.comparingLong(record -> record.key().value()));
        List<SensorContribution> contributions = new ArrayList<>(arrays.size());
        for (ComponentRecord array : arrays) {
            resolve(ship, array, runtime).ifPresent(contributions::add);
        }
        return List.copyOf(contributions);
    }

    /** Installed survey arrays only, in the same order used by the sweep. */
    public List<ComponentKey> surveyArrays(ShipKey ship) {
        return registry.byCapability(ship, SensorTypes.SENSOR_ARRAY).stream()
                .filter(array -> array.typeId().equals(SensorTypes.SURVEY_ARRAY))
                .map(ComponentRecord::key).sorted(Comparator.comparingLong(ComponentKey::value)).toList();
    }

    /** A borrowable survey dish must pass the same physical checks as the actual sweep. */
    public boolean availableSurvey(ShipKey ship, ComponentKey key, SensorArrayRuntime runtime) {
        return registry.get(key, ship).value()
                .filter(array -> array.typeId().equals(SensorTypes.SURVEY_ARRAY))
                .flatMap(array -> resolve(ship, array, runtime))
                .filter(dev.voidcraft.model.sensor.SensorSuiteMath::contributes).isPresent();
    }

    private Optional<SensorContribution> resolve(
            ShipKey ship, ComponentRecord array, SensorArrayRuntime runtime) {
        // The type's hardware, in the array's own class (Issue #271). Applied on top of the
        // lookup rather than inside it, so a test that drives hardware the shipped catalog does
        // not contain still gets the class scaling every shipped array gets.
        // A listener's reach is its own per-class table, not the class scaling (plan 8.10).
        boolean listening = SensorTypes.isListener(array.typeId());
        Optional<SensorArrayTuning> tuning = listening ? SensorTypes.tuningOf(array.typeId(), array.grade())
                : tunings.apply(array.typeId()).map(hardware -> hardware.inClass(array.grade()));
        if (tuning.isEmpty()) {
            return Optional.empty();
        }
        Optional<ComponentExtension> extension = array.extension();
        if (extension.isEmpty() || !(extension.get() instanceof SensorExtension sensor)) {
            return Optional.empty();
        }
        return Optional.of(new SensorContribution(
                ship,
                array.key(),
                array.placement(),
                tuning.get(),
                // A listener is always passive, whatever mode it was set to (ADR-0184 D5).
                runtime.stateOf(ship, array.key(), listening ? SensorMode.PASSIVE : sensor.mode()),
                healthPermille(array.health()),
                power.powered(ship, array.key()),
                array.operatingState(),
                listening));
    }

    private static int healthPermille(ComponentHealth health) {
        if (health.maximum() <= 0) {
            return 0;
        }
        long permille = (long) health.current() * 1000L / health.maximum();
        return (int) Math.max(0L, Math.min(1000L, permille));
    }
}
