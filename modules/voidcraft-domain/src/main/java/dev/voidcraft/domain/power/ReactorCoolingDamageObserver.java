package dev.voidcraft.domain.power;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/** Turns committed generator strikes into the bounded retained cooling-path fault ADR-0017 owns. */
public final class ReactorCoolingDamageObserver implements DamageCommitObserver {

    /** A direct component strike leaves a cooling loop half-effective until a physical repair. */
    public static final int DAMAGE_PERMILLE = 500;

    private final ComponentRegistry components;
    private final ReactorThermalSystem reactors;

    public ReactorCoolingDamageObserver(ComponentRegistry components, ReactorThermalSystem reactors) {
        this.components = Objects.requireNonNull(components, "components");
        this.reactors = Objects.requireNonNull(reactors, "reactors");
    }

    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        for (ComponentStrike strike : plan.componentStrikes()) {
            if (strike.healthAfter().current() >= strike.healthBefore().current()) {
                continue;
            }
            ComponentRecord component = components.get(strike.key(), plan.ship().ship()).value().orElse(null);
            if (component != null && component.typeId().equals(PowerTypes.GENERATOR)) {
                reactors.damageCooling(plan.ship(), strike.key(), DAMAGE_PERMILLE);
            }
        }
    }
}
