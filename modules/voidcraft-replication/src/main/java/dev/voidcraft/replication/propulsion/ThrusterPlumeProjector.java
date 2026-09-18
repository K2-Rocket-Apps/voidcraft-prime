package dev.voidcraft.replication.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.propulsion.ActuatorCommand;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Turns one ship's committed propulsion solution into the bounded set of plumes a client may be
 * told about.
 *
 * <p>This is the server's half of Issue #157's presentation contract and the one place the
 * disclosure rule is applied. Three things are decided here and nowhere else:
 *
 * <ul>
 *   <li><b>Only light travels.</b> An actuator below
 *       {@link ActuatorPlumeSample#MIN_VISIBLE_MAGNITUDE} is not published, and neither is an
 *       excluded one — it never reaches the allocator's command list at all. A ship's thruster
 *       layout is interior structural information; what leaves the server is the subset of it that
 *       is currently emitting light, which is exactly what an observer outside the hull can
 *       already see. An idle bank discloses nothing because nothing is sent for it.</li>
 *   <li><b>No reason, ever.</b> {@code ActuatorExclusionReason} distinguishes a heat lockout from
 *       a power starvation from destruction, and that is a diagnosis of a ship's interior state
 *       rather than something visible from outside it. It stays on the crew-only paths that
 *       already carry it — the Helm console's counts and {@code /voidcraftdev inspect flight} —
 *       and never rides this channel. What does ride is one bit,
 *       {@link ActuatorPlumeSample#impaired()}, which says a plume sputters; the magnitude beside
 *       it already carries the same information, since it is normalised against the
 *       <i>rated</i> maximum and a degraded actuator therefore reports a smaller one.</li>
 *   <li><b>The set is capped.</b> A capital ship can carry many more actuators than
 *       {@link ThrusterPlumeStyle#MAX_PLUMES_PER_SHIP}, so the hardest-burning ones are selected
 *       and the rest are dropped. The bandwidth and the client's per-frame cost are therefore
 *       functions of the cap, not of a hull's thruster count.</li>
 * </ul>
 *
 * <p>Pure and engine-agnostic: it names no Minecraft, no Valkyrien Skies, and no transport type,
 * so the whole disclosure and cap policy is unit-testable with no server running.
 */
public final class ThrusterPlumeProjector {

    /**
     * How far a fraction may sit below one before an actuator counts as held below its rating.
     *
     * <p>{@link FeasibleActuator} already guarantees both fractions are in {@code (0, 1]}, so this
     * only absorbs the arithmetic noise of a fraction that was computed rather than authored.
     */
    private static final double FULL_FRACTION_TOLERANCE = 1e-9;

    private final int maxPlumesPerShip;

    /** A projector with the shipped per-ship cap. */
    public ThrusterPlumeProjector() {
        this(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP);
    }

    /**
     * @param maxPlumesPerShip the most plumes one ship may publish, positive
     */
    public ThrusterPlumeProjector(int maxPlumesPerShip) {
        if (maxPlumesPerShip <= 0) {
            throw new IllegalArgumentException(
                    "maxPlumesPerShip must be positive, got " + maxPlumesPerShip);
        }
        this.maxPlumesPerShip = maxPlumesPerShip;
    }

    /**
     * Projects one committed solution.
     *
     * @param solution the tick's committed propulsion answer for one ship
     * @return the plumes to publish, ordered by component key so two ticks with the same burn
     *     produce equal lists; empty when nothing on the ship is visibly firing
     */
    public List<ActuatorPlumeSample> project(PropulsionSolution solution) {
        Objects.requireNonNull(solution, "solution");
        Map<ComponentKey, FeasibleActuator> feasible = new LinkedHashMap<>();
        for (FeasibleActuator actuator : solution.feasibility().feasible()) {
            feasible.put(actuator.descriptor().key(), actuator);
        }
        List<Candidate> candidates = new ArrayList<>();
        for (ActuatorCommand command : solution.allocation().commands()) {
            FeasibleActuator actuator = feasible.get(command.key());
            if (actuator == null) {
                // A command with no feasible actuator behind it cannot happen: the allocator is
                // only ever given the reduced set. Skipped rather than asserted because this runs
                // in the publish phase of a live tick, where refusing to draw beats throwing.
                continue;
            }
            ActuatorDescriptor descriptor = actuator.descriptor();
            double applied = command.forceNewtons().length();
            if (!Double.isFinite(applied)) {
                continue;
            }
            double magnitude = ActuatorPlumeSample.quantize(
                    applied / descriptor.maxThrustNewtons());
            if (magnitude < ActuatorPlumeSample.MIN_VISIBLE_MAGNITUDE) {
                continue;
            }
            candidates.add(new Candidate(
                    descriptor.key(),
                    ActuatorPlumeSample.of(
                            descriptor.applicationInModel(),
                            descriptor.thrustDirection(),
                            descriptor.actuatorClass(),
                            magnitude,
                            impaired(actuator))));
        }
        return select(candidates);
    }

    private List<ActuatorPlumeSample> select(List<Candidate> candidates) {
        if (candidates.size() > maxPlumesPerShip) {
            // Brightest first, and the component key breaks a tie so the selection is a function
            // of the burn rather than of the order the commands happened to arrive in.
            candidates.sort(Comparator
                    .comparingDouble((Candidate candidate) -> candidate.sample().magnitude())
                    .reversed()
                    .thenComparingLong(candidate -> candidate.key().value()));
            candidates = new ArrayList<>(candidates.subList(0, maxPlumesPerShip));
        }
        candidates.sort(Comparator.comparingLong(candidate -> candidate.key().value()));
        List<ActuatorPlumeSample> plumes = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            plumes.add(candidate.sample());
        }
        return List.copyOf(plumes);
    }

    private static boolean impaired(FeasibleActuator actuator) {
        return actuator.healthFraction() < 1.0 - FULL_FRACTION_TOLERANCE
                || actuator.powerFraction() < 1.0 - FULL_FRACTION_TOLERANCE;
    }

    /** One actuator that survived the visibility floor, with the key the cap sorts by. */
    private record Candidate(ComponentKey key, ActuatorPlumeSample sample) {
    }
}
