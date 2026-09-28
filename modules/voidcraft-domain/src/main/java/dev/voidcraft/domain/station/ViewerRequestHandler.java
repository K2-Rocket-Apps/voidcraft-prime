package dev.voidcraft.domain.station;

import dev.voidcraft.domain.viewscreen.ViewerOrigin;
import dev.voidcraft.domain.viewscreen.ViewerSelectionBook;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:viewscreen.request_view}: one press on the main viewer's controls (ADR-0078
 * D3).
 *
 * <p>The pipeline has already proved what matters: the session is authenticated and seated on this
 * ship, its role holds the {@code VIEWSCREEN} domain, it holds its station's control lease, and the
 * operator is still at the console. A press from somebody who is not seated, or whose lease has lapsed,
 * never reaches here. The ship is the envelope's own and a ship has one main viewer, so the only target
 * shape is {@link CommandTarget.None}. Stage 10 applies the request to the ship's selection with a
 * server origin.
 */
@CalledOn(ThreadRole.GAME)
public final class ViewerRequestHandler implements StationCommandHandler {

    private final ViewerSelectionBook selections;

    /**
     * @param selections the server's per-ship viewer selections
     */
    public ViewerRequestHandler(ViewerSelectionBook selections) {
        this.selections = Objects.requireNonNull(selections, "selections");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.VIEWSCREEN_REQUEST_VIEW;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ViewerRequestPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ViewerRequest request = ((CommandPayload.ViewerRequestPayload) command.envelope().payload()).request();
        if (selections.request(ViewerOrigin.SERVER, command.envelope().ship().ship(), request).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(), command.session().station()));
    }
}
