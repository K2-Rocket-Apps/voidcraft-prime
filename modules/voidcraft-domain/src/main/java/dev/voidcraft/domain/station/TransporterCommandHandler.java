package dev.voidcraft.domain.station;

import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies the Transporter Operations console's five commands through {@link TransportOperations} (ADR-0152). The
 * pipeline has already proved role (the TRANSPORTER domain), lease, rate, sequence and context; the ship is the
 * envelope's own and the target is always {@link CommandTarget.None}. A refusal is translated into the station's fault
 * vocabulary; the operation keeps the precise {@link TransportFaultCode} for the console's status line.
 */
@CalledOn(ThreadRole.GAME)
public final class TransporterCommandHandler implements StationCommandHandler {

    private final StationCommandKind kind;
    private final TransportOperations operations;

    private TransporterCommandHandler(StationCommandKind kind, TransportOperations operations) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.operations = Objects.requireNonNull(operations, "operations");
    }

    /**
     * One handler for each transporter command.
     *
     * @param operations the authoritative transport operations
     * @return the eleven handlers
     */
    public static List<StationCommandHandler> all(TransportOperations operations) {
        return List.of(
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_SELECT_TARGET, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_LOCK, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_ENERGIZE, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_ABORT, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_SET_STANDBY, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_SELECT_SITE, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_ACKNOWLEDGE_VACUUM, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_SELECT_DEPLOYMENT, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_SELECT_STATION, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_SELECT_BEACON, operations),
                new TransporterCommandHandler(StationCommandKinds.TRANSPORTER_EXTRACT_BEACON, operations));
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
        if (kind.equals(StationCommandKinds.TRANSPORTER_SELECT_TARGET)) {
            return payload instanceof CommandPayload.TransporterTargetPayload;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_SELECT_SITE)) {
            return payload instanceof CommandPayload.TransporterSitePayload;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_SELECT_DEPLOYMENT)) {
            return payload instanceof CommandPayload.TransporterDeployPayload;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_SELECT_STATION)) {
            return payload instanceof CommandPayload.TransporterStationPayload;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_SELECT_BEACON)
                || kind.equals(StationCommandKinds.TRANSPORTER_EXTRACT_BEACON)) {
            return payload instanceof CommandPayload.TransporterBeaconPayload;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_ENERGIZE)) {
            return payload instanceof CommandPayload.TransporterEnergizePayload;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_SET_STANDBY)) {
            return payload instanceof CommandPayload.TransporterStandbyPayload;
        }
        if (kind.equals(StationCommandKinds.TRANSPORTER_ACKNOWLEDGE_VACUUM)) {
            return payload instanceof CommandPayload.TransporterVacuumPayload;
        }
        return payload instanceof CommandPayload.TransporterCorePayload;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        var ship = command.envelope().ship();
        CommandPayload payload = command.envelope().payload();
        long tick = command.tick().tick();
        Optional<TransportFaultCode> refused;
        if (payload instanceof CommandPayload.TransporterTargetPayload target) {
            refused = operations.selectTarget(ship, new ComponentKey(target.core()),
                    new ComponentKey(target.sourcePad()),
                    target.destinationShip() == 0 ? ship.ship()
                            : new dev.voidcraft.model.ship.ShipKey(target.destinationShip()),
                    new ComponentKey(target.destinationPad()));
        } else if (payload instanceof CommandPayload.TransporterSitePayload site) {
            refused = operations.selectSite(ship, new ComponentKey(site.core()), new ComponentKey(site.sourcePad()),
                    site.destinationShip() == 0 ? ship.ship()
                            : new dev.voidcraft.model.ship.ShipKey(site.destinationShip()),
                    new dev.voidcraft.model.space.BlockCell(site.floorX(), site.floorY(), site.floorZ()));
        } else if (payload instanceof CommandPayload.TransporterDeployPayload deploy) {
            refused = operations.selectDeployment(ship, new ComponentKey(deploy.core()),
                    new ComponentKey(deploy.sourcePad()));
        } else if (payload instanceof CommandPayload.TransporterStationPayload station) {
            refused = operations.selectStation(ship, new ComponentKey(station.core()),
                    new ComponentKey(station.sourcePad()), new dev.voidcraft.model.celestial.CelestialKey(
                            station.stationNamespace(), station.stationPath()), station.site());
        } else if (payload instanceof CommandPayload.TransporterBeaconPayload beacon) {
            refused = kind.equals(StationCommandKinds.TRANSPORTER_EXTRACT_BEACON)
                    ? operations.extractAtBeacon(ship, new ComponentKey(beacon.core()), beacon.beacon(), tick)
                    : operations.selectBeacon(ship, new ComponentKey(beacon.core()),
                            new ComponentKey(beacon.sourcePad()), beacon.beacon());
        } else if (payload instanceof CommandPayload.TransporterEnergizePayload energize) {
            refused = operations.energize(ship, new ComponentKey(energize.core()), energize.selfDelayTicks(),
                    Optional.of(command.session().actor()), tick);
        } else if (payload instanceof CommandPayload.TransporterStandbyPayload standby) {
            refused = operations.setStandby(ship, new ComponentKey(standby.core()), standby.standby(), tick);
        } else if (payload instanceof CommandPayload.TransporterVacuumPayload vacuum) {
            refused = operations.acknowledgeVacuum(ship, new ComponentKey(vacuum.core()), vacuum.acknowledged());
        } else if (kind.equals(StationCommandKinds.TRANSPORTER_LOCK)) {
            refused = operations.lock(ship, new ComponentKey(((CommandPayload.TransporterCorePayload) payload).core()));
        } else {
            refused = operations.abort(ship, new ComponentKey(((CommandPayload.TransporterCorePayload) payload).core()),
                    tick);
        }
        return refused.map(fault -> StationFault.of(translate(fault), command.session().ship(),
                command.session().station()));
    }

    static StationFaultCode translate(TransportFaultCode code) {
        return switch (code) {
            case NOT_AUTHORIZED, AUTHORIZATION_REQUIRED -> StationFaultCode.NO_PERMISSION;
            case NOT_CREW -> StationFaultCode.NOT_CREW;
            case MATCH_RULES, STANDBY, OPERATION_IN_PROGRESS, COOLING_DOWN, NO_TARGET, STALE_OPERATION,
                    INVOLUNTARY_DISABLED, NO_SCAN, NO_TRACK, PATTERN_LOCK_REQUIRED, TARGET_IMMUNE ->
                    StationFaultCode.WRONG_CONTEXT;
            case RATE_LIMITED -> StationFaultCode.RATE_LIMITED;
            case POWER_INSUFFICIENT, POWER_INTERRUPTED, OVERHEATED, LOCK_TOO_WEAK, LOCK_LOST, OUT_OF_RANGE, JAMMED,
                    SCRAMBLED, COMMUNICATOR_DEPLETED ->
                    StationFaultCode.INSUFFICIENT_RESOURCE;
            default -> StationFaultCode.COMPONENT_UNAVAILABLE;
        };
    }
}
