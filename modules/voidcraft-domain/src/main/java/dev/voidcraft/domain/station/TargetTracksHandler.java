package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.sensor.ContactToken;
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
 * Applies {@code voidcraft:targeting.set_tracks} (ADR-0106): replaces the contacts a Tactical seat tracks beside
 * its designation.
 *
 * <p>The list is stored for the submitting seat only, as its designation is, and holds the seat's own opaque
 * tokens; nothing is solved here. A token the seat does not hold, or no longer holds, solves to nothing when a
 * bank fire or the lock system reads it, so a stale entry costs nothing and can name nobody else's contact.
 * Every permission (WEAPONS, the seat's lease) is the pipeline's, before this runs.
 */
@CalledOn(ThreadRole.GAME)
public final class TargetTracksHandler implements StationCommandHandler {

    private final ObserverDirectory observers;
    private final TargetDesignationRegistry designations;

    /**
     * @param observers how a session becomes the seat that holds the tracks
     * @param designations every seat's designation and track list
     */
    public TargetTracksHandler(ObserverDirectory observers, TargetDesignationRegistry designations) {
        this.observers = Objects.requireNonNull(observers, "observers");
        this.designations = Objects.requireNonNull(designations, "designations");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TARGETING_SET_TRACKS;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TargetTracksPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        Objects.requireNonNull(command, "command");
        Optional<ObserverContext> observer = observers.observerFor(command.session());
        if (observer.isEmpty()) {
            return Optional.of(StationFault.of(
                    StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(), command.session().station()));
        }
        List<ContactToken> tokens = ((CommandPayload.TargetTracksPayload) command.envelope().payload())
                .contactTokens().stream().map(ContactToken::new).toList();
        designations.track(observer.get().id(), tokens);
        return Optional.empty();
    }
}
