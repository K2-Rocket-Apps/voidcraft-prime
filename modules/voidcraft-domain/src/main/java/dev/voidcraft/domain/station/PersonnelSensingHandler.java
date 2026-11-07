package dev.voidcraft.domain.station;

import dev.voidcraft.domain.transporter.PersonnelSensing;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.transporter.TransportFaultCode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code transporter.scan_ship} and {@code transporter.pattern_lock} (ADR-0155 D2): a seat holding the TRANSPORTER
 * domain starts or stops a transporter scan of another ship, and holds or releases a pattern lock on one of the life
 * signs it tracks. The pipeline has proved role, lease, rate and context; the sensing decides everything else from the
 * server's own knowledge, so a client can name a ship or a number but never a position.
 */
@CalledOn(ThreadRole.GAME)
public final class PersonnelSensingHandler implements StationCommandHandler {

    private final StationCommandKind kind;
    private final PersonnelSensing sensing;

    private PersonnelSensingHandler(StationCommandKind kind, PersonnelSensing sensing) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.sensing = Objects.requireNonNull(sensing, "sensing");
    }

    /**
     * @param sensing the personnel sensing
     * @return the scan and pattern-lock handlers
     */
    public static List<StationCommandHandler> all(PersonnelSensing sensing) {
        return List.of(new PersonnelSensingHandler(StationCommandKinds.TRANSPORTER_SCAN_SHIP, sensing),
                new PersonnelSensingHandler(StationCommandKinds.TRANSPORTER_PATTERN_LOCK, sensing));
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
        return kind.equals(StationCommandKinds.TRANSPORTER_SCAN_SHIP)
                ? payload instanceof CommandPayload.TransporterScanPayload
                : payload instanceof CommandPayload.TransporterPatternPayload;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        var ship = command.envelope().ship();
        long tick = command.tick().tick();
        Optional<TransportFaultCode> refused;
        if (command.envelope().payload() instanceof CommandPayload.TransporterScanPayload scan) {
            refused = sensing.scan(ship, new ComponentKey(scan.core()),
                    scan.ship() == 0 ? Optional.empty() : Optional.of(new ShipKey(scan.ship())), tick);
        } else {
            CommandPayload.TransporterPatternPayload pattern =
                    (CommandPayload.TransporterPatternPayload) command.envelope().payload();
            refused = sensing.patternLock(ship, new ComponentKey(pattern.core()), pattern.label(), tick);
        }
        return refused.map(fault -> StationFault.of(TransporterCommandHandler.translate(fault),
                command.session().ship(), command.session().station()));
    }
}
