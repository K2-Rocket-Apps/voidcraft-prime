package dev.voidcraft.domain.station;

import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.model.sensor.ContactToken;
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
import java.util.OptionalLong;

/**
 * Applies {@code voidcraft:nav.set_target}: the Helm seat selecting, or clearing, its own
 * navigation target (Issue #283, ADR-0077).
 *
 * <p>The Helm's counterpart of {@link TargetSelectionHandler} and {@link TargetReleaseHandler}, in
 * NAVIGATION rather than WEAPONS: the Helm does not hold WEAPONS, and granting it to reach
 * designation would also have granted it every fire key. The rules are the targeting handlers' own.
 * The token is resolved against the submitting session's seat, so a token copied from anyone else
 * names nothing, and every failure — no seat, no such contact, a contact the seat cannot navigate
 * by — is the one merged {@link StationFaultCode#TARGET_UNAVAILABLE}. Clearing a selection that is
 * not there is not a refusal.
 */
@CalledOn(ThreadRole.GAME)
public final class NavTargetHandler implements StationCommandHandler {

    private final ObserverDirectory observers;
    private final NavigableContacts contacts;

    /**
     * @param observers how a seated session becomes the seat whose knowledge it holds
     * @param contacts which of a seat's contacts it can navigate by, and its selection
     */
    public NavTargetHandler(ObserverDirectory observers, NavigableContacts contacts) {
        this.observers = Objects.requireNonNull(observers, "observers");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.NAV_SET_TARGET;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.NavTargetPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        Optional<ObserverContext> seat = observers.observerFor(command.session());
        if (seat.isEmpty()) {
            return Optional.of(unavailable(command));
        }
        OptionalLong token = tokenOf(command);
        if (token.isPresent()
                && contacts.resolve(seat.get().id(), new ContactToken(token.getAsLong())).isEmpty()) {
            return Optional.of(unavailable(command));
        }
        return Optional.empty();
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        Optional<ObserverContext> seat = observers.observerFor(command.session());
        if (seat.isEmpty()) {
            return Optional.of(unavailable(command));
        }
        OptionalLong token = tokenOf(command);
        if (token.isEmpty()) {
            contacts.clear(seat.get().id());
            return Optional.empty();
        }
        ContactToken contact = new ContactToken(token.getAsLong());
        if (contacts.resolve(seat.get().id(), contact).isEmpty()) {
            return Optional.of(unavailable(command));
        }
        contacts.select(seat.get().id(), contact);
        return Optional.empty();
    }

    private static OptionalLong tokenOf(AdmittedCommand command) {
        return ((CommandPayload.NavTargetPayload) command.envelope().payload()).contactToken();
    }

    private static StationFault unavailable(AdmittedCommand command) {
        return StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(), command.session().station());
    }
}
