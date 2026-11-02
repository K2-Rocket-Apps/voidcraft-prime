package dev.voidcraft.domain.station;

import dev.voidcraft.domain.automation.ShipAutomationBook;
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
 * Applies {@code voidcraft:automation.request_edit} (ADR-0147 D2): one change to the ship's automation rules or
 * switches from her Automation Console.
 *
 * <p>Who may make it is the pipeline's, before this runs: the seat's own session on this ship (stage 1), the
 * AUTOMATION domain, which only the Automation Console's role holds (stage 6), the seat's own lease, its context and
 * match crew (stage 7). What is left here is the rule set's own: a stale revision is {@code SUPERSEDED}, a full ship
 * {@code INSUFFICIENT_RESOURCE}, a rule that is not there {@code TARGET_UNAVAILABLE}. A seat can only ever change
 * its own ship: the envelope's ship is the session's.
 */
@CalledOn(ThreadRole.GAME)
public final class AutomationEditHandler implements StationCommandHandler {

    private final ShipAutomationBook book;

    /**
     * @param book where every ship's automation is kept
     */
    public AutomationEditHandler(ShipAutomationBook book) {
        this.book = Objects.requireNonNull(book, "book");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.AUTOMATION_REQUEST_EDIT;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.AutomationEditPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        return command.envelope().ship().ship().equals(command.session().ship())
                ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(),
                        command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.AutomationEditPayload payload =
                (CommandPayload.AutomationEditPayload) command.envelope().payload();
        return book.apply(command.session().ship(), payload.edit(), command.session().actor(), command.tick().tick())
                .map(code -> StationFault.of(code, command.session().ship(), command.session().station()));
    }
}
