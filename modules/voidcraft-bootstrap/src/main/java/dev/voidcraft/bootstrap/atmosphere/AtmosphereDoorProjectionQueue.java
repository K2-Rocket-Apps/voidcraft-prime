package dev.voidcraft.bootstrap.atmosphere;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Bounded event-to-cell work queue for the server-side door-state projection.
 *
 * <p>Normal component changes enqueue only the changed cell. A full record scan is reserved for
 * the one admission pass after a lifecycle incarnation is discovered or activated.
 */
final class AtmosphereDoorProjectionQueue {

    private final Set<ShipKey> fullProjectionShips = new LinkedHashSet<>();
    private final Map<ShipKey, Map<BlockCell, Boolean>> pendingStates = new LinkedHashMap<>();

    void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.to() == ShipLifecycleState.DISCOVERED
                || transition.to() == ShipLifecycleState.ACTIVE) {
            pendingStates.remove(transition.after().ship());
            fullProjectionShips.add(transition.after().ship());
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            pendingStates.remove(transition.after().ship());
            fullProjectionShips.remove(transition.after().ship());
        }
    }

    void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            if (AtmosphereTypes.isAtmosphereType(transferred.before().typeId())) {
                queue(transferred.before(), false);
            }
            if (AtmosphereTypes.isAtmosphereType(transferred.after().typeId())) {
                queue(transferred.after(), openOf(transferred.after()));
            }
            return;
        }
        ComponentRecord record = event instanceof ComponentEvent.Registered registered
                ? registered.record()
                : event instanceof ComponentEvent.Updated updated
                        ? updated.after()
                        : ((ComponentEvent.Removed) event).record();
        if (!AtmosphereTypes.isAtmosphereType(record.typeId())) {
            return;
        }
        if (event instanceof ComponentEvent.Updated updated
                && !updated.before().placement().cell().equals(record.placement().cell())) {
            queueCell(record.ship(), updated.before().placement().cell(), false);
        }
        queue(record, !(event instanceof ComponentEvent.Removed) && openOf(record));
    }

    boolean isEmpty() {
        return fullProjectionShips.isEmpty() && pendingStates.isEmpty();
    }

    boolean requiresFull(ShipKey ship) {
        return fullProjectionShips.contains(ship);
    }

    boolean tracks(ShipKey ship) {
        return fullProjectionShips.contains(ship) || pendingStates.containsKey(ship);
    }

    Map<BlockCell, Boolean> targets(ShipKey ship, Iterable<ComponentRecord> fullRecords) {
        Map<BlockCell, Boolean> targets = new LinkedHashMap<>(
                pendingStates.getOrDefault(ship, Map.of()));
        if (requiresFull(ship)) {
            for (ComponentRecord record : fullRecords) {
                if (AtmosphereTypes.isAtmosphereType(record.typeId())) {
                    targets.put(record.placement().cell(), openOf(record));
                }
            }
        }
        return targets;
    }

    void complete(ShipKey ship) {
        fullProjectionShips.remove(ship);
        pendingStates.remove(ship);
    }

    private void queue(ComponentRecord record, boolean open) {
        queueCell(record.ship(), record.placement().cell(), open);
    }

    private void queueCell(ShipKey ship, BlockCell cell, boolean open) {
        pendingStates.computeIfAbsent(ship, ignored -> new LinkedHashMap<>()).put(cell, open);
    }

    private static boolean openOf(ComponentRecord record) {
        return record.extension()
                .filter(DoorExtension.class::isInstance)
                .map(DoorExtension.class::cast)
                .map(DoorExtension::open)
                .orElse(false);
    }
}
