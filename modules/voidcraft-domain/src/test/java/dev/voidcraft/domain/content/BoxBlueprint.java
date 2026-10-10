package dev.voidcraft.domain.content;

import dev.voidcraft.domain.content.structure.BlockBox;
import dev.voidcraft.domain.content.structure.StructureBlueprint;
import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/** A solid box of one material, with optional chests, that counts how often it is asked about a cell. */
final class BoxBlueprint implements StructureBlueprint {

    final AtomicLong asked = new AtomicLong();
    private final BlockBox box;
    private final SpaceMaterial material;
    private final Map<Long, List<LootStack>> chests = new HashMap<>();
    private BlockBox hollow;

    BoxBlueprint(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, SpaceMaterial material) {
        this.box = new BlockBox(minX, minY, minZ, maxX, maxY, maxZ);
        this.material = material;
    }

    static BoxBlueprint cube(int half, SpaceMaterial material) {
        return new BoxBlueprint(-half, -half, -half, half, half, half, material);
    }

    /** @return this, with a box of cells the blueprint leaves empty: a hollow */
    BoxBlueprint withHollow(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        hollow = new BlockBox(minX, minY, minZ, maxX, maxY, maxZ);
        return this;
    }

    BoxBlueprint withChest(int dx, int dy, int dz, List<LootStack> stacks) {
        chests.put(FakeRealizationWorld.key(dx, dy, dz), stacks);
        return this;
    }

    long cells() {
        return box.volume();
    }

    @Override
    public BlockBox bounds() {
        return box;
    }

    @Override
    public Optional<SpaceMaterial> materialAt(int dx, int dy, int dz) {
        asked.incrementAndGet();
        if (chests.containsKey(FakeRealizationWorld.key(dx, dy, dz))) {
            return Optional.of(SpaceMaterial.LOOT_CHEST);
        }
        if (hollow != null && hollow.contains(dx, dy, dz)) {
            return Optional.empty();
        }
        return box.contains(dx, dy, dz) ? Optional.of(material) : Optional.empty();
    }

    @Override
    public Optional<List<LootStack>> lootAt(int dx, int dy, int dz) {
        return Optional.ofNullable(chests.get(FakeRealizationWorld.key(dx, dy, dz)));
    }
}
