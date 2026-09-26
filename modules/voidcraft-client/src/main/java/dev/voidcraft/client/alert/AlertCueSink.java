package dev.voidcraft.client.alert;

import dev.voidcraft.model.alert.ShipAlertKind;

/**
 * Where a raised {@link AlertCue} goes. The default plays nothing, because no alert sample exists
 * yet; see {@link AlertCue}.
 */
@FunctionalInterface
public interface AlertCueSink {

    /** Plays nothing. */
    AlertCueSink NONE = (cue, kind) -> {
    };

    /**
     * Raises one cue.
     *
     * @param cue the severity cue
     * @param kind the alert that raised it, for a sink that wants to vary the sample by kind
     */
    void raise(AlertCue cue, ShipAlertKind kind);
}
