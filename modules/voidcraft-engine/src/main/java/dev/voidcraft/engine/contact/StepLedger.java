package dev.voidcraft.engine.contact;

import dev.voidcraft.model.space.WorldVector;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * The energy and momentum of one contact group in one step: what was there, what came in, where it went and what is
 * left. What does not add up is not hidden, it is the residual.
 *
 * @param motionBefore    joules of motion before the step
 * @param motionAfter     joules of motion after it
 * @param outsideWork     joules that gravity, engines and the like put in, below zero when they took some out
 * @param spent           joules for each line; a line that is not named is zero
 * @param unpaidDamage    joules of damage that slowed nobody
 * @param momentumBefore  newton seconds before the step
 * @param momentumAfter   newton seconds after it
 * @param outsideImpulse  newton seconds that gravity, engines and the like put in
 * @param momentumAway    newton seconds the ground, broken blocks and water took
 */
public record StepLedger(double motionBefore, double motionAfter, double outsideWork, Map<EnergyLine, Double> spent,
        double unpaidDamage, WorldVector momentumBefore, WorldVector momentumAfter, WorldVector outsideImpulse,
        WorldVector momentumAway) {

    public StepLedger {
        Objects.requireNonNull(momentumBefore, "momentumBefore");
        Objects.requireNonNull(momentumAfter, "momentumAfter");
        Objects.requireNonNull(outsideImpulse, "outsideImpulse");
        Objects.requireNonNull(momentumAway, "momentumAway");
        Map<EnergyLine, Double> every = new EnumMap<>(EnergyLine.class);
        for (EnergyLine line : EnergyLine.values()) {
            every.put(line, spent.getOrDefault(line, 0.0));
        }
        spent = Collections.unmodifiableMap(every);
    }

    /** Joules on one line. */
    public double spent(EnergyLine line) {
        return spent.get(line);
    }

    /** Joules on all lines together. */
    public double spentInAll() {
        double sum = 0.0;
        for (double joules : spent.values()) {
            sum += joules;
        }
        return sum;
    }

    /** Joules that do not add up. */
    public double energyResidual() {
        return motionBefore + outsideWork - motionAfter - spentInAll();
    }

    /** Newton seconds that do not add up. */
    public WorldVector momentumResidual() {
        return momentumBefore.plus(outsideImpulse).minus(momentumAfter).minus(momentumAway);
    }
}
