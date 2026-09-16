package dev.voidcraft.domain.damage;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.ship.ShipLifecycleState;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Server-owned automation principals, bound to an exact current ship incarnation. */
public final class ServerAutomationActors implements ShipLifecycleListener {

    private static final int MAX_SHIPS = 4_096;
    private final Map<ShipKey, Entry> actors = new LinkedHashMap<>();
    private final Optional<ShipDirectory> directory;

    /** An unbound registry is permanently disabled, for older station-only compositions. */
    public ServerAutomationActors() {
        directory = Optional.empty();
    }

    public ServerAutomationActors(ShipDirectory directory) {
        this.directory = Optional.of(Objects.requireNonNull(directory, "directory"));
    }

    /** Called only by trusted server automation state, never by a command payload. */
    public void register(ShipHandle source, ActorKey actor) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(actor, "actor");
        if (!current(source)) {
            throw new IllegalArgumentException("automation source ship is not current and active");
        }
        if (!actors.containsKey(source.ship()) && actors.size() >= MAX_SHIPS) {
            throw new IllegalStateException("automation actor registry is full");
        }
        actors.put(source.ship(), new Entry(source, actor));
    }

    public void forget(ShipKey source) {
        actors.remove(Objects.requireNonNull(source, "source"));
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        forget(Objects.requireNonNull(transition, "transition").before().ship());
    }

    public Optional<DamageProvenance> provenanceFor(ShipHandle source) {
        Objects.requireNonNull(source, "source");
        Entry current = actors.get(source.ship());
        return current != null && current.source().equals(source) && current(source)
                ? Optional.of(DamageProvenance.automation(current.actor(), source.ship()))
                : Optional.empty();
    }

    private boolean current(ShipHandle source) {
        if (directory.isEmpty()) {
            return false;
        }
        var resolved = directory.orElseThrow().resolve(source.ship());
        var state = directory.orElseThrow().stateOf(source.ship());
        return resolved.isAvailable() && resolved.orElseThrow().equals(source)
                && state.isAvailable() && state.orElseThrow() == ShipLifecycleState.ACTIVE;
    }

    private record Entry(ShipHandle source, ActorKey actor) {
    }
}
