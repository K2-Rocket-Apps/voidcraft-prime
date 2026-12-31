package dev.voidcraft.replication.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.propulsion.ActuatorCommand;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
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
 *       excluded one — it never reaches the allocator's command list at all, and
 *       {@code ActuatorFeasibility.exclusions()} carries no descriptor, so an excluded actuator
 *       has no position here to leak. A ship's thruster layout is interior structural
 *       information; what leaves the server is the subset of it that is currently emitting light.
 *       An idle bank discloses nothing because nothing is sent for it.</li>
 *   <li><b>No reason, ever.</b> {@code ActuatorExclusionReason} distinguishes a heat lockout from
 *       a power starvation from destruction, and that is a diagnosis of a ship's interior state
 *       rather than something visible from outside it. It stays on the crew-only paths that
 *       already carry it — the Helm console's counts and {@code /voidcraftdev inspect flight} —
 *       and never rides this channel. What does ride is one bit,
 *       {@link ActuatorPlumeSample#impaired()}, and that bit <i>is</i> extra information: the
 *       published magnitude is health &times; power &times; throttle, so a healthy actuator at
 *       half throttle and a half-health actuator at full throttle report the same number and an
 *       observer cannot tell them apart without it. Publishing it is a deliberate, narrow
 *       disclosure — one bit, only while the actuator is firing, and only the fact that something
 *       is holding it below its rating, never what — taken because Issue #157 requires a degraded
 *       actuator to be visually distinct. ADR-0042 D3 records the trade.</li>
 *   <li><b>The set is capped, and it is sticky.</b> A capital ship can carry many more actuators
 *       than {@link ThrusterPlumeStyle#MAX_PLUMES_PER_SHIP}, so the hardest-burning ones are
 *       selected — but re-picking the brightest set from scratch every publication made the drawn
 *       nozzles reshuffle several times a second on exactly the ship the cap exists for. A review
 *       measured six of twelve nozzles changing identity per publication on the capital fixture.
 *       {@link #SELECTION_HYSTERESIS} is the fix: an actuator already being drawn keeps its place
 *       unless something is beating it by a margin a viewer could actually see.</li>
 * </ul>
 *
 * <p>Pure and engine-agnostic: it names no Minecraft, no Valkyrien Skies, and no transport type,
 * so the whole disclosure and cap policy is unit-testable with no server running. Stateless, too —
 * the stickiness above reads the previously published set the caller passes in, which the
 * {@link ThrusterPlumeCoordinator} already holds, rather than keeping a second per-ship map that
 * would need its own retention rule.
 */
public final class ThrusterPlumeProjector {

    /**
     * How much brighter a contender has to be before it takes a place from an actuator already
     * being drawn.
     *
     * <p>Fifteen percent of rated thrust — five times {@code MAGNITUDE_EPSILON}, so an actuator
     * cannot be swapped out by a difference too small to republish for. Without it the selection
     * is a function of an instantaneous ordering that a manoeuvre reshuffles continuously; with
     * it, the set changes when the burn changes.
     */
    public static final double SELECTION_HYSTERESIS = 0.15;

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
     * Projects one committed solution with nothing already on screen.
     *
     * @param solution the tick's committed propulsion answer for one ship
     * @return the plumes to publish, ordered by component key
     */
    public List<ActuatorPlumeSample> project(PropulsionSolution solution) {
        return project(solution, List.of());
    }

    /**
     * Projects one committed solution, keeping the set a client is already drawing where it can.
     *
     * @param solution the tick's committed propulsion answer for one ship
     * @param previouslyPublished the last set delivered for this ship, empty when there is none
     * @return the plumes to publish, ordered by component key so two ticks with the same burn
     *     produce equal lists; empty when nothing on the ship is visibly firing
     */
    public List<ActuatorPlumeSample> project(
            PropulsionSolution solution, List<ActuatorPlumeSample> previouslyPublished) {
        return project(solution, previouslyPublished, dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.ZERO);
    }

    /** Converts raw actuator placement into offsets from this publication's explicit stable model anchor. */
    public List<ActuatorPlumeSample> project(
            PropulsionSolution solution, List<ActuatorPlumeSample> previouslyPublished,
            dev.voidcraft.model.space.ModelPoint modelAnchor) {
        Objects.requireNonNull(solution, "solution");
        Objects.requireNonNull(previouslyPublished, "previouslyPublished");
        Objects.requireNonNull(modelAnchor, "modelAnchor");
        if (!dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.validAnchor(modelAnchor)) {
            return List.of();
        }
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
            ActuatorPlumeSample sample = sampleOf(actuator, command, modelAnchor);
            if (sample != null) {
                candidates.add(new Candidate(actuator.descriptor().key(), sample));
            }
        }
        return select(candidates, previouslyPublished);
    }

    /**
     * Which of a published set's plumes are still visibly firing in a committed solution, each as it burns now.
     *
     * <p>The coordinator's question on every tick inside its interval, so it is the cheap one: it neither builds every
     * actuator's sample nor sorts, and it ignores the cap. A published plume the cap would now give to a brighter
     * engine is still burning; one whose engine is throttled below sight, excluded, broken off or gone is not.
     *
     * @param solution the tick's committed propulsion answer for one ship
     * @param published the set last delivered for it, at most the per-ship cap
     * @param modelAnchor the anchor {@code published} was projected against
     * @return those of {@code published} still firing, in the order given
     */
    public List<ActuatorPlumeSample> stillBurning(PropulsionSolution solution,
            List<ActuatorPlumeSample> published, dev.voidcraft.model.space.ModelPoint modelAnchor) {
        Objects.requireNonNull(solution, "solution");
        Objects.requireNonNull(published, "published");
        Objects.requireNonNull(modelAnchor, "modelAnchor");
        if (published.isEmpty() || !dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.validAnchor(modelAnchor)) {
            return List.of();
        }
        // Published positions are offsets from the anchor, quantized; compare like with like.
        Map<ComponentKey, FeasibleActuator> drawn = new LinkedHashMap<>();
        for (FeasibleActuator actuator : solution.feasibility().feasible()) {
            ActuatorDescriptor descriptor = actuator.descriptor();
            ModelPoint offset = dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.relative(
                    descriptor.applicationInModel(), modelAnchor);
            if (!ActuatorPlumeSample.withinWireRange(offset)) {
                continue;
            }
            ModelPoint position = ActuatorPlumeSample.quantizePosition(offset);
            for (ActuatorPlumeSample was : published) {
                if (was.position().equals(position) && was.actuatorClass() == descriptor.actuatorClass()) {
                    drawn.put(descriptor.key(), actuator);
                    break;
                }
            }
        }
        List<ActuatorPlumeSample> burning = new ArrayList<>(drawn.size());
        if (!drawn.isEmpty()) {
            for (ActuatorCommand command : solution.allocation().commands()) {
                FeasibleActuator actuator = drawn.get(command.key());
                ActuatorPlumeSample sample = actuator == null ? null : sampleOf(actuator, command, modelAnchor);
                if (sample != null) {
                    burning.add(sample);
                }
            }
        }
        return ThrusterPlumeCoordinator.survivors(published, burning);
    }

    /** One commanded actuator as the wire would carry it, or null when it is not visibly firing or cannot be placed. */
    private static ActuatorPlumeSample sampleOf(
            FeasibleActuator actuator, ActuatorCommand command, ModelPoint modelAnchor) {
        ActuatorDescriptor descriptor = actuator.descriptor();
        double applied = command.forceNewtons().length();
        if (!Double.isFinite(applied)) {
            return null;
        }
        double magnitude = ActuatorPlumeSample.quantize(applied / descriptor.maxThrustNewtons());
        if (magnitude < ActuatorPlumeSample.MIN_VISIBLE_MAGNITUDE) {
            return null;
        }
        var position = dev.voidcraft.model.propulsion.ThrusterPlumeOrigin.relative(
                descriptor.applicationInModel(), modelAnchor);
        if (!ActuatorPlumeSample.withinWireRange(position)) {
            // Only the displacement from the transmitted origin is wire-bounded. Real shipyard
            // coordinates are large; an actuator beyond the relative wire span is still refused.
            return null;
        }
        return ActuatorPlumeSample.of(
                position, descriptor.thrustDirection(), descriptor.actuatorClass(), magnitude, impaired(actuator));
    }

    private List<ActuatorPlumeSample> select(
            List<Candidate> candidates, List<ActuatorPlumeSample> previouslyPublished) {
        if (candidates.size() > maxPlumesPerShip) {
            // Brightest first, and the component key breaks a tie so the selection is a function
            // of the burn rather than of the order the commands happened to arrive in.
            candidates.sort(Comparator
                    .comparingDouble((Candidate candidate) -> candidate.sample().magnitude())
                    .reversed()
                    .thenComparingLong(candidate -> candidate.key().value()));
            candidates = applyHysteresis(candidates, previouslyPublished);
        }
        candidates.sort(Comparator.comparingLong(candidate -> candidate.key().value()));
        List<ActuatorPlumeSample> plumes = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            plumes.add(candidate.sample());
        }
        return List.copyOf(plumes);
    }

    /**
     * Keeps an actuator that is already being drawn in the set unless a contender beats it by
     * {@link #SELECTION_HYSTERESIS}.
     *
     * <p>Bounded: one pass over the candidates already sorted by magnitude, then at most one swap
     * per place in the set. Deterministic: both the incumbents and the contenders are walked in
     * that same sorted order, so the answer is a function of the burn and the last published set.
     *
     * @param brightestFirst every candidate, sorted by magnitude descending with the key as a
     *     tie-break
     * @param previouslyPublished the last set delivered for this ship
     * @return the chosen candidates, at most the per-ship cap
     */
    private List<Candidate> applyHysteresis(
            List<Candidate> brightestFirst, List<ActuatorPlumeSample> previouslyPublished) {
        List<Candidate> chosen = new ArrayList<>(brightestFirst.subList(0, maxPlumesPerShip));
        if (previouslyPublished.isEmpty()) {
            return chosen;
        }
        List<Candidate> contenders = brightestFirst.subList(maxPlumesPerShip, brightestFirst.size());
        for (Candidate incumbent : contenders) {
            if (!wasPublished(incumbent, previouslyPublished)) {
                continue;
            }
            int weakest = weakestNewcomer(chosen, previouslyPublished);
            if (weakest < 0) {
                // Every place is already held by something the client is drawing.
                break;
            }
            double margin = chosen.get(weakest).sample().magnitude()
                    - incumbent.sample().magnitude();
            if (margin < SELECTION_HYSTERESIS) {
                chosen.set(weakest, incumbent);
            }
        }
        return chosen;
    }

    /** The dimmest chosen candidate that the client is not already drawing, or -1. */
    private static int weakestNewcomer(
            List<Candidate> chosen, List<ActuatorPlumeSample> previouslyPublished) {
        int weakest = -1;
        for (int index = 0; index < chosen.size(); index++) {
            if (wasPublished(chosen.get(index), previouslyPublished)) {
                continue;
            }
            if (weakest < 0 || chosen.get(index).sample().magnitude()
                    < chosen.get(weakest).sample().magnitude()) {
                weakest = index;
            }
        }
        return weakest;
    }

    /**
     * Whether this actuator is one the client is already drawing.
     *
     * <p>Matched on position and family rather than on a component key, because a component key
     * is exactly what this channel does not disclose: the previously published set is the wire
     * form, and the wire form has no key in it.
     */
    private static boolean wasPublished(
            Candidate candidate, List<ActuatorPlumeSample> previouslyPublished) {
        for (ActuatorPlumeSample published : previouslyPublished) {
            if (published.position().equals(candidate.sample().position())
                    && published.actuatorClass() == candidate.sample().actuatorClass()) {
                return true;
            }
        }
        return false;
    }

    private static boolean impaired(FeasibleActuator actuator) {
        return actuator.healthFraction() < 1.0 - FULL_FRACTION_TOLERANCE
                || actuator.powerFraction() < 1.0 - FULL_FRACTION_TOLERANCE;
    }

    /** One actuator that survived the visibility floor, with the key the cap sorts by. */
    private record Candidate(ComponentKey key, ActuatorPlumeSample sample) {
    }
}
