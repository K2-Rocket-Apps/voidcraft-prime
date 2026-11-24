package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.drone.ShipCargoPort;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The fake ship adapter's container inventory for the same first-spawn operation as a physical preset. */
final class ScenarioDroneCargo implements ShipCargoPort {
    private final Map<ShipKey, Map<BlockTypeId, Integer>> cargo = new HashMap<>();

    boolean stock(ShipKey ship, List<BlockCell> cells, List<RepairMaterial> materials) {
        int slots = materials.stream().mapToInt(m -> (m.count() + 63) / 64).sum();
        if (slots > cells.size() * 27 || cargo.containsKey(ship)) {
            throw new IllegalStateException("Invalid first-spawn locker load on " + ship);
        }
        Map<BlockTypeId, Integer> load = new HashMap<>();
        materials.forEach(m -> load.put(m.type(), m.count()));
        cargo.put(ship, load);
        return true;
    }

    int count(ShipKey ship, BlockTypeId type) {
        return cargo.getOrDefault(ship, Map.of()).getOrDefault(type, 0);
    }

    @Override
    public List<RepairMaterial> observedCargo(ShipKey ship) {
        return cargo.getOrDefault(ship, Map.of()).entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .map(e -> new RepairMaterial(e.getKey(), e.getValue())).toList();
    }

    @Override
    public int withdraw(ShipKey ship, BlockTypeId type, int max) {
        int current = count(ship, type);
        int amount = Math.min(current, max);
        if (amount > 0) {
            cargo.get(ship).put(type, current - amount);
        }
        return amount;
    }

    @Override
    public int deposit(ShipKey ship, BlockTypeId type, int count) {
        cargo.computeIfAbsent(ship, key -> new HashMap<>()).merge(type, count, Integer::sum);
        return count;
    }
}
