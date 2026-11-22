package dev.voidcraft.domain.station;

import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.model.hullfield.HullFieldFaultCode;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies the Defense console's four commands through the hull field system (ADR-0148): polarization on or off,
 * its power level, and the stealth mode. Breach containment has no switch: it is up whenever the ship has power
 * (the owner's ruling, ADR-0148 D4).
 *
 * <p>The pipeline has already proved role (the DEFENSE domain), lease, rate and context; the ship is the envelope's
 * own and the target is always {@link CommandTarget.None}. What the hull field system refuses is translated into the
 * station's fault vocabulary, and the system keeps the precise reason for the console's warning strip.
 */
@CalledOn(ThreadRole.GAME)
public final class DefenseCommandHandler implements StationCommandHandler {

    private final StationCommandKind kind;
    private final HullFieldSystem fields;

    private DefenseCommandHandler(StationCommandKind kind, HullFieldSystem fields) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.fields = Objects.requireNonNull(fields, "fields");
    }

    /**
     * One handler for each Defense console command.
     *
     * @param fields the authoritative hull field system
     * @return the four handlers
     */
    public static List<StationCommandHandler> all(HullFieldSystem fields) {
        return List.of(
                new DefenseCommandHandler(StationCommandKinds.DEFENSE_SET_POLARIZATION, fields),
                new DefenseCommandHandler(StationCommandKinds.DEFENSE_SET_POLARIZATION_POWER, fields),
                new DefenseCommandHandler(StationCommandKinds.DEFENSE_SET_STEALTH, fields));
    }

    @Override
    public StationCommandKind kind() {
        return kind;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        if (!(target instanceof CommandTarget.None)) {
            return false;
        }
        if (kind.equals(StationCommandKinds.DEFENSE_SET_POLARIZATION)) {
            return payload instanceof CommandPayload.DefensePolarizationPayload;
        }
        if (kind.equals(StationCommandKinds.DEFENSE_SET_POLARIZATION_POWER)) {
            return payload instanceof CommandPayload.DefensePowerPayload;
        }
        return payload instanceof CommandPayload.DefenseStealthPayload;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload payload = command.envelope().payload();
        HullFieldSystem.Result<?> result;
        if (payload instanceof CommandPayload.DefensePolarizationPayload polarization) {
            result = fields.setPolarization(command.envelope().ship(), polarization.enabled(), command.tick());
        } else if (payload instanceof CommandPayload.DefensePowerPayload power) {
            result = fields.setPowerLevel(command.envelope().ship(), power.level(), command.tick());
        } else {
            CommandPayload.DefenseStealthPayload stealth = (CommandPayload.DefenseStealthPayload) payload;
            result = fields.setStealth(command.envelope().ship(), stealth.mode(), command.tick());
        }
        if (result.applied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(translate(result.fault().orElseThrow()), command.session().ship(),
                command.session().station()));
    }

    static StationFaultCode translate(HullFieldFaultCode code) {
        return switch (code) {
            case SHIP_UNKNOWN -> StationFaultCode.SHIP_NOT_LOADED;
            case NO_EMITTER, NO_DEVICE, EMITTER_LOST, NOT_COVERED, TOO_LARGE, CLUSTER_LIMIT ->
                    StationFaultCode.COMPONENT_UNAVAILABLE;
            case UNPOWERED, OVERHEATED, INTEGRITY_EXHAUSTED, UNSTABLE -> StationFaultCode.INSUFFICIENT_RESOURCE;
            case SHIELDS_STILL_UP, IN_RECOVERY, MODE_EXCLUSIVE, CLEARED, CLOAKED, MATCH_FORBIDS, IN_WARP ->
                    StationFaultCode.WRONG_CONTEXT;
            case INVALID_VALUE -> StationFaultCode.MALFORMED;
        };
    }
}
