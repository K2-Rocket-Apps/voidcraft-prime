package dev.voidcraft.domain.station;

import dev.voidcraft.domain.planet.PlanetTransitionRequests;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Applies {@code voidcraft:nav.planet_transition} (Issue #41, ADR-0170 D1): the Helm asks the planet runtime to
 * insert her into a body's orbit, release her from it, or cancel. The pipeline has already decided identity, crew,
 * role, lease, replay and lifecycle; the runtime decides the route stage, condition, policy, crew aboard, state
 * compatibility and backpressure from committed state, and answers every refusal by name to the crew on its own
 * channel. Here a refusal is also folded onto the station fault vocabulary, so a press that changed nothing is never
 * acknowledged {@code APPLIED}.
 */
@CalledOn(ThreadRole.GAME)
public final class PlanetTransitionHandler implements StationCommandHandler {

    private final Supplier<Optional<PlanetTransitionRequests>> planets;

    /**
     * @param planets the planet runtime, empty while it is not running
     */
    public PlanetTransitionHandler(Supplier<Optional<PlanetTransitionRequests>> planets) {
        this.planets = Objects.requireNonNull(planets, "planets");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.NAV_PLANET_TRANSITION;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.PlanetTransitionPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.PlanetTransitionPayload payload =
                (CommandPayload.PlanetTransitionPayload) command.envelope().payload();
        Optional<PlanetTransitionRequests> runtime = planets.get();
        if (runtime.isEmpty()) {
            return Optional.of(fault(command, StationFaultCode.COMPONENT_UNAVAILABLE));
        }
        var envelope = command.envelope();
        String key = "s" + envelope.session().session() + "." + envelope.session().incarnation() + "#"
                + envelope.sequence();
        var answer = runtime.orElseThrow().request(new PlanetTransitionRequests.Ask(envelope.ship(), payload.intent(),
                payload.body(), payload.target(), String.valueOf(command.session().actor()), key, command.tick()));
        if (answer.accepted()) {
            return Optional.empty();
        }
        return Optional.of(fault(command, codeOf(answer.refusal())));
    }

    /** The station fault a named refusal is folded onto; the name itself reaches the crew on the planet channel. */
    public static StationFaultCode codeOf(Refusal refusal) {
        return switch (refusal) {
            case NONE -> throw new IllegalArgumentException("an accepted request has no fault");
            case STALE_EPOCH -> StationFaultCode.LIFECYCLE_INVALIDATED;
            case SHIP_NOT_ACTIVE -> StationFaultCode.SHIP_NOT_LOADED;
            case BUSY, QUEUE_FULL -> StationFaultCode.LIFECYCLE_BUSY;
            case UNKNOWN_BODY, NOT_BOUND, OUT_OF_RANGE, TARGET_OUTSIDE_CHART -> StationFaultCode.TARGET_UNAVAILABLE;
            case DISABLED, UNAVAILABLE, OBSTRUCTED -> StationFaultCode.COMPONENT_UNAVAILABLE;
            case WRONG_DIMENSION, WRONG_REGION, SHIP_DESTROYED, POLICY, CREW, INCOMPATIBLE_STATE, NOTHING_TO_CANCEL,
                    TOO_LATE, HULL_LIMIT -> StationFaultCode.WRONG_CONTEXT;
        };
    }

    private static StationFault fault(AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(code, command.session().ship(), command.session().station());
    }
}
