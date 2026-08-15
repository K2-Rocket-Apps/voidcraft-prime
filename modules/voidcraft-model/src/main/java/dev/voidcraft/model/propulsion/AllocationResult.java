package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the allocator produced: commands, what they achieve, and what they explicitly do not.
 *
 * <p>The residual is first-class because the issue forbids the alternative: an allocator that
 * cannot meet a demand must say so and by how much, never quietly submit torque no actuator
 * produced. {@code requested = achieved + residual} holds exactly by construction — the residual
 * is computed as the difference — so a consumer summing commands against the request cannot find
 * an unattributed remainder.
 *
 * @param requested the demanded wrench about the centre of mass
 * @param achieved the summed contribution of every command
 * @param residual requested minus achieved, the part no available actuator supplied
 * @param commands one command per feasible actuator, in component-key order; zero-throttle
 *     commands are included so a diagnostic can show an actuator that was seen and left idle
 * @param sweepsUsed how many coordinate-descent sweeps ran; at most the settings' cap
 * @param outcome the classification of how this ended
 */
public record AllocationResult(
        Wrench requested,
        Wrench achieved,
        Wrench residual,
        List<ActuatorCommand> commands,
        int sweepsUsed,
        AllocationOutcome outcome) {

    public AllocationResult {
        Objects.requireNonNull(requested, "requested");
        Objects.requireNonNull(achieved, "achieved");
        Objects.requireNonNull(residual, "residual");
        Objects.requireNonNull(commands, "commands");
        Objects.requireNonNull(outcome, "outcome");
        commands = List.copyOf(commands);
        if (sweepsUsed < 0) {
            throw new IllegalArgumentException("sweeps used must not be negative, got " + sweepsUsed);
        }
    }

    /**
     * The keys of every actuator pinned at its limit.
     *
     * @return saturated actuator keys, in command order
     */
    public Set<ComponentKey> saturatedKeys() {
        return commands.stream()
                .filter(ActuatorCommand::saturated)
                .map(ActuatorCommand::key)
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
    }
}
