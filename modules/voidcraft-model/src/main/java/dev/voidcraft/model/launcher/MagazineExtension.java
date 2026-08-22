package dev.voidcraft.model.launcher;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Locale;
import java.util.Objects;

/**
 * Type-owned state for one magazine, persisted with its component. Placement and health live on
 * {@code ComponentRecord}; this carries which launcher this magazine feeds, which munition family
 * it is loaded with, and the rounds/reload state {@link MagazineState} tracks.
 *
 * @param typeId which registered magazine type this payload belongs to
 * @param feedsLauncher the component this magazine supplies rounds to; a bare reference only —
 *     whether that key currently resolves to a live launcher component is the registry's concern,
 *     checked by {@code LauncherSystem}, not this record
 * @param loadedKind the munition family this magazine is loaded with
 * @param state the mutable rounds/reload state
 */
public record MagazineExtension(
        ComponentTypeId typeId, ComponentKey feedsLauncher, MunitionKind loadedKind, MagazineState state)
        implements ComponentExtension {

    /** Schema version 1: the fields above, big-endian. */
    public static final int SCHEMA_VERSION = 1;

    public MagazineExtension {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(feedsLauncher, "feedsLauncher");
        Objects.requireNonNull(loadedKind, "loadedKind");
        Objects.requireNonNull(state, "state");
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT,
                "magazine:kind=%s rounds=%d reload=%d feeds=%s",
                loadedKind, state.roundsLoaded(), state.reloadTicksRemaining(), feedsLauncher);
    }

    /**
     * This extension with a different rounds/reload state. The outer {@code loadedKind} is derived
     * from {@code newState.loadedKind()} rather than carried over from this instance, so a state
     * change that also changes the loaded munition family cannot leave the two fields disagreeing.
     *
     * @param newState the updated state
     * @return the updated payload
     */
    public MagazineExtension withState(MagazineState newState) {
        return new MagazineExtension(typeId, feedsLauncher, newState.loadedKind(), newState);
    }
}
