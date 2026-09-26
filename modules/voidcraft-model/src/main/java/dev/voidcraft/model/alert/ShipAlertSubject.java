package dev.voidcraft.model.alert;

import dev.voidcraft.model.alert.ShipAlertKind.SubjectType;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * What one alert occurrence names aboard its <i>own</i> hull: a shield region, a component, a cell,
 * a reactor node, a conduit network, or a pressure path.
 *
 * <p>There is deliberately no way to name anything that is not the alerting ship's own. No other
 * ship's key, no contact token, no attacker, no target: an alert whose natural wording would name
 * one ({@link ShipAlertKind#TORPEDO_INCOMING}, {@link ShipAlertKind#TARGET_LOCK_LOST},
 * {@link ShipAlertKind#JAMMING_DETECTED}) is {@link SubjectType#NONE}. That is Issue #161's
 * disclosure rule made structural: an alert cannot leak a target the observer is not entitled to,
 * because the type an alert is carried in cannot hold one. Who may see even an own-ship subject is
 * decided by relevance at projection time.
 *
 * @param type what is named
 * @param id the named identifier's value; zero for {@link SubjectType#CELL}
 * @param cell the ship-local cell, present only for {@link SubjectType#CELL}
 */
public record ShipAlertSubject(SubjectType type, long id, Optional<BlockCell> cell) {

    public ShipAlertSubject {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(cell, "cell");
        if (type == SubjectType.NONE) {
            throw new IllegalArgumentException("a subject names something; use an empty Optional for none");
        }
        if ((type == SubjectType.CELL) != cell.isPresent()) {
            throw new IllegalArgumentException("a cell is carried if and only if the subject is a cell");
        }
        if (type == SubjectType.CELL ? id != 0L : id < 0L) {
            throw new IllegalArgumentException("subject id out of range for " + type + ": " + id);
        }
        if (type == SubjectType.REGION && id >= ShieldRegion.values().length) {
            throw new IllegalArgumentException("no shield region " + id);
        }
    }

    public static ShipAlertSubject region(ShieldRegion region) {
        return new ShipAlertSubject(SubjectType.REGION, Objects.requireNonNull(region, "region").ordinal(),
                Optional.empty());
    }

    public static ShipAlertSubject component(ComponentKey component) {
        return new ShipAlertSubject(SubjectType.COMPONENT, Objects.requireNonNull(component, "component").value(),
                Optional.empty());
    }

    public static ShipAlertSubject cell(BlockCell cell) {
        return new ShipAlertSubject(SubjectType.CELL, 0L, Optional.of(Objects.requireNonNull(cell, "cell")));
    }

    public static ShipAlertSubject reactor(PowerNodeId node) {
        return new ShipAlertSubject(SubjectType.REACTOR, Objects.requireNonNull(node, "node").value(),
                Optional.empty());
    }

    public static ShipAlertSubject network(PowerNetworkId network) {
        return new ShipAlertSubject(SubjectType.NETWORK, Objects.requireNonNull(network, "network").value(),
                Optional.empty());
    }

    public static ShipAlertSubject connection(ConnectionId connection) {
        return new ShipAlertSubject(SubjectType.CONNECTION,
                Objects.requireNonNull(connection, "connection").value(), Optional.empty());
    }

    /**
     * The shield region this subject names.
     *
     * @return the region, empty unless this is a region subject
     */
    public Optional<ShieldRegion> shieldRegion() {
        return type == SubjectType.REGION ? Optional.of(ShieldRegion.values()[(int) id]) : Optional.empty();
    }
}
