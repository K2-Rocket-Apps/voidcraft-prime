package dev.voidcraft.domain.station;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.model.ship.ShipKey;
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

/**
 * Applies {@code voidcraft:tractor.set_auto_level} (tractor v2): the commanding ship's tractor level, Manual, Auto
 * group or Auto catch. The pipeline has decided who may send it: a seat whose role holds the TRACTOR domain, under
 * its own lease, at a console of the ship. Stage 9 accepts only the session's own ship.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorAutoLevelHandler implements StationCommandHandler {

    private final TractorSystem tractors;

    /** @param tractors the authoritative tractor system */
    public TractorAutoLevelHandler(TractorSystem tractors) {
        this.tractors = Objects.requireNonNull(tractors, "tractors");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRACTOR_SET_AUTO_LEVEL;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TractorAutoLevelPayload && target instanceof CommandTarget.OnShip;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ShipKey named = ((CommandTarget.OnShip) command.envelope().target()).ship();
        boolean ok = named.equals(command.session().ship()) && named.equals(command.envelope().ship().ship());
        return ok ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(), command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.TractorAutoLevelPayload payload =
                (CommandPayload.TractorAutoLevelPayload) command.envelope().payload();
        TractorCommandResult result = tractors.setAutoLevel(TractorCommandOrigin.SERVER,
                command.envelope().ship().ship(), payload.level());
        if (result.isApplied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(TractorFaultTranslation.translate(result.refusal().orElseThrow()),
                command.session().ship(), command.session().station()));
    }
}
