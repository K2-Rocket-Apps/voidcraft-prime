package dev.voidcraft.model.presentation;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;

/** Rotating ship admission bounds all lookups and possible writes, including unloaded cells. */
public final class MachineryProjectionBudget {

    public static final int PER_SHIP = 32;
    public static final int GLOBAL = 128;
    private int cursor;

    /** Returns an immutable selection; the caller examines at most PER_SHIP records per ship. */
    public List<ShipKey> select(List<ShipKey> ships) {
        if (ships.isEmpty()) {
            cursor = 0;
            return List.of();
        }
        int count = Math.min(ships.size(), GLOBAL / PER_SHIP);
        List<ShipKey> selected = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            selected.add(ships.get(Math.floorMod(cursor + i, ships.size())));
        }
        cursor = Math.floorMod(cursor + count, ships.size());
        return List.copyOf(selected);
    }
}
