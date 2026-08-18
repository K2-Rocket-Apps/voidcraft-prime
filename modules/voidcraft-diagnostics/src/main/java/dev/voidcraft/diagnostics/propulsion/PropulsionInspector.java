package dev.voidcraft.diagnostics.propulsion;

import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.ActuatorCommand;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded diagnostic inspection of the latest propulsion solution.
 *
 * <p>This is the surface that answers "why did the ship not turn?": the requested versus achieved
 * wrench, the residual, each actuator's commanded contribution, and the named reason for every
 * exclusion. Summaries are diagnostic phrases derived from retained authoritative state — never a
 * second computation of it — and the per-actuator list is capped so a mega-ship cannot turn one
 * inspection into an unbounded payload.
 */
@CalledOn(ThreadRole.GAME)
public final class PropulsionInspector {

    /** The most actuator lines one inspection returns; the count is always reported in full. */
    public static final int DEFAULT_ACTUATOR_LIMIT = 64;

    private final PropulsionSystem system;
    private final int actuatorLimit;

    /**
     * @param system the live propulsion state
     */
    public PropulsionInspector(PropulsionSystem system) {
        this(system, DEFAULT_ACTUATOR_LIMIT);
    }

    /**
     * @param system the live propulsion state
     * @param actuatorLimit the most actuator lines one inspection returns; positive
     */
    public PropulsionInspector(PropulsionSystem system, int actuatorLimit) {
        this.system = Objects.requireNonNull(system, "system");
        if (actuatorLimit < 1) {
            throw new IllegalArgumentException("actuator limit must be positive, got " + actuatorLimit);
        }
        this.actuatorLimit = actuatorLimit;
    }

    /**
     * Inspects one ship's latest solution.
     *
     * @param ship the ship
     * @return the inspection, empty when no solve has committed for that ship
     */
    public Optional<ShipInspection> inspect(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Optional<PropulsionSolution> latest = system.solutionOf(ship);
        if (latest.isEmpty()) {
            return Optional.empty();
        }
        PropulsionSolution solution = latest.get();
        List<String> actuatorLines = new ArrayList<>();
        for (ActuatorCommand command : solution.allocation().commands()) {
            if (actuatorLines.size() == actuatorLimit) {
                break;
            }
            actuatorLines.add(String.format(Locale.ROOT,
                    "%s:throttle=%.3f:force=%s:torque=%s",
                    command.key(),
                    command.throttle(),
                    vector(command.contribution().forceNewtons().x(),
                            command.contribution().forceNewtons().y(),
                            command.contribution().forceNewtons().z()),
                    vector(command.contribution().torqueNewtonMetres().x(),
                            command.contribution().torqueNewtonMetres().y(),
                            command.contribution().torqueNewtonMetres().z())));
        }
        List<String> exclusionLines = new ArrayList<>();
        for (Map.Entry<ComponentKey, ActuatorExclusionReason> exclusion
                : solution.feasibility().exclusions().entrySet()) {
            if (exclusionLines.size() == actuatorLimit) {
                break;
            }
            exclusionLines.add(exclusion.getKey() + ":excluded=" + exclusion.getValue());
        }
        return Optional.of(new ShipInspection(
                ship,
                solution.tick().tick(),
                solution.allocation().outcome(),
                publishedLine(ship),
                wrenchLine("requested", solution.allocation().requested()),
                wrenchLine("achieved", solution.allocation().achieved()),
                wrenchLine("residual", solution.allocation().residual()),
                solution.feasibility().feasible().size(),
                solution.feasibility().exclusions().size(),
                solution.allocation().saturatedKeys().size(),
                actuatorLines,
                exclusionLines));
    }

    /**
     * What P10 last handed the physics port, as a phrase.
     *
     * <p>Separate from {@code achieved} on purpose. They are the same wrench on a healthy tick,
     * and the two diverging is precisely the failure {@code PropulsionSystem.publish} can produce
     * on its own: a solution stamped with another tick or another incarnation is published as
     * {@code Wrench.ZERO} rather than as the force it computed. Reading only the achieved wrench
     * cannot tell that apart from a wrench that reached the backend intact.
     */
    private String publishedLine(ShipKey ship) {
        return system.lastPublishedFrame(ship)
                .map(frame -> "published:v" + frame.frameVersion()
                        + ":tick=" + frame.sourceTick().tick()
                        + ":generation=" + frame.generation().value()
                        + ":" + wrenchLine("wrench", frame.wrench()))
                .orElse("published:none");
    }

    private static String wrenchLine(String label, Wrench wrench) {
        return label
                + ":F=" + vector(
                        wrench.forceNewtons().x(), wrench.forceNewtons().y(), wrench.forceNewtons().z())
                + ":T=" + vector(
                        wrench.torqueNewtonMetres().x(),
                        wrench.torqueNewtonMetres().y(),
                        wrench.torqueNewtonMetres().z());
    }

    private static String vector(double x, double y, double z) {
        return String.format(Locale.ROOT, "(%.1f,%.1f,%.1f)", x, y, z);
    }

    /**
     * Bounded per-ship inspection payload.
     *
     * @param ship the ship
     * @param tick the solved tick
     * @param outcome how the allocation ended
     * @param published the actuator frame P10 last published, as a diagnostic phrase
     * @param requested the demanded wrench, as a diagnostic phrase
     * @param achieved what the commands sum to, as a diagnostic phrase
     * @param residual what no actuator supplied, as a diagnostic phrase
     * @param feasibleCount actuators the solver saw
     * @param excludedCount actuators removed before solving
     * @param saturatedCount actuators pinned at their limit
     * @param actuatorLines per-actuator contribution phrases, capped
     * @param exclusionLines per-actuator exclusion phrases, capped
     */
    public record ShipInspection(
            ShipKey ship,
            long tick,
            AllocationOutcome outcome,
            String published,
            String requested,
            String achieved,
            String residual,
            int feasibleCount,
            int excludedCount,
            int saturatedCount,
            List<String> actuatorLines,
            List<String> exclusionLines) {

        public ShipInspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(published, "published");
            Objects.requireNonNull(requested, "requested");
            Objects.requireNonNull(achieved, "achieved");
            Objects.requireNonNull(residual, "residual");
            Objects.requireNonNull(actuatorLines, "actuatorLines");
            Objects.requireNonNull(exclusionLines, "exclusionLines");
            actuatorLines = List.copyOf(actuatorLines);
            exclusionLines = List.copyOf(exclusionLines);
        }
    }
}
