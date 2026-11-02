package dev.voidcraft.application.automation;

import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;

/**
 * What the rule engine reads of one ship (ADR-0146 D3), composed at bootstrap from the systems' published views. Each
 * call is bounded: a snapshot reads O(1) views plus her compartments, and a component lookup is a one-cell region
 * query or a capability index read.
 */
public interface AutomationReadings {

    /**
     * @param ship the ship
     * @param tick now
     * @return her state as of last tick's commit
     */
    AutomationSnapshot read(ShipKey ship, TickStamp tick);

    /**
     * @param ship the ship
     * @return her reactors, in the Engineering console's order
     */
    List<ComponentKey> reactors(ShipKey ship);

    /**
     * @param ship the ship
     * @return her sensor arrays, in the Science console's order
     */
    List<ComponentKey> sensorArrays(ShipKey ship);

    /**
     * The breaker, door or airlock controller at one ship-local cell.
     *
     * @param ship the ship
     * @param cell the cell
     * @param kind which of the three is wanted
     * @return its key, empty when none of that kind is there
     */
    Optional<ComponentKey> componentAt(ShipKey ship, BlockCell cell, AutomationActionKind kind);

    /**
     * Every breaker, door or airlock controller she carries, for the console's picker.
     *
     * @param ship the ship
     * @param kind which of the three
     * @param limit the most to list
     * @return their cells, in key order
     */
    List<BlockCell> cellsOf(ShipKey ship, AutomationActionKind kind, int limit);
}
