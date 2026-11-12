package dev.voidcraft.domain.station;

import dev.voidcraft.domain.transporter.InhibitorFields;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A transport inhibitor's mode (plan section 5.8), set from the Transporter console
 * ({@code transporter.set_inhibitor}), the Defense console ({@code defense.set_inhibitor}) or Damage Control
 * ({@code damage_control.set_inhibitor}). The pipeline has proved role, lease, rate and context; the inhibitor is the
 * ship's own by its key, and its mode is written in P8.
 */
@CalledOn(ThreadRole.GAME)
public final class InhibitorModeHandler implements StationCommandHandler {

    private final StationCommandKind kind;
    private final InhibitorFields inhibitors;

    private InhibitorModeHandler(StationCommandKind kind, InhibitorFields inhibitors) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.inhibitors = Objects.requireNonNull(inhibitors, "inhibitors");
    }

    /**
     * @param inhibitors the inhibitors
     * @return the three handlers, one a console
     */
    public static List<StationCommandHandler> all(InhibitorFields inhibitors) {
        return List.of(new InhibitorModeHandler(StationCommandKinds.TRANSPORTER_SET_INHIBITOR, inhibitors),
                new InhibitorModeHandler(StationCommandKinds.DEFENSE_SET_INHIBITOR, inhibitors),
                new InhibitorModeHandler(StationCommandKinds.DAMAGE_CONTROL_SET_INHIBITOR, inhibitors));
    }

    @Override
    public StationCommandKind kind() {
        return kind;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return target instanceof CommandTarget.None && payload instanceof CommandPayload.TransporterInhibitorPayload;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.TransporterInhibitorPayload payload =
                (CommandPayload.TransporterInhibitorPayload) command.envelope().payload();
        return inhibitors.request(command.envelope().ship().ship(), new ComponentKey(payload.inhibitor()),
                payload.mode()).map(fault -> StationFault.of(TransporterCommandHandler.translate(fault),
                        command.session().ship(), command.session().station()));
    }
}
