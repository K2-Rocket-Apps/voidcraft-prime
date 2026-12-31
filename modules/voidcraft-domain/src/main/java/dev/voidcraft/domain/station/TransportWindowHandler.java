package dev.voidcraft.domain.station;

import dev.voidcraft.domain.transporter.TransportWindows;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code shield.open_transport_window} (ADR-0156, plan section 12.3): Tactical (or a one-seat ship's Conn) stands one
 * of her shield regions down for a friendly transport. The region is really down for the window, so fire passes it; a
 * hostile transport is still refused across it.
 */
@CalledOn(ThreadRole.GAME)
public final class TransportWindowHandler implements StationCommandHandler {

    private final TransportWindows windows;

    /**
     * @param windows the transport windows
     */
    public TransportWindowHandler(TransportWindows windows) {
        this.windows = Objects.requireNonNull(windows, "windows");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SHIELD_OPEN_TRANSPORT_WINDOW;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return target instanceof CommandTarget.None && (payload instanceof CommandPayload.TransportWindowPayload
                || payload instanceof CommandPayload.TransportWindowReleasePayload);
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        if (command.envelope().payload() instanceof CommandPayload.TransportWindowReleasePayload release) {
            windows.closeManual(command.envelope().ship(), release.region());
            return Optional.empty();
        }
        var window = (CommandPayload.TransportWindowPayload) command.envelope().payload();
        ShieldResult<Boolean> result = windows.open(command.envelope().ship(), window.region(),
                window.durationTicks(), command.tick().tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(ShieldFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(), command.session().station()));
    }
}
