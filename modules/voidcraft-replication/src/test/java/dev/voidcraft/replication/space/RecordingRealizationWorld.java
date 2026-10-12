package dev.voidcraft.replication.space;

import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.RealizationWorld;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A world in a map that every chunk of which is resident unless a test says otherwise. */
final class RecordingRealizationWorld implements RealizationWorld {

    final Map<Long, SpaceMaterial> blocks = new HashMap<>();
    final Set<Long> nonResident = new HashSet<>();
    final Map<Long, Integer> renewals = new HashMap<>();
    int writes;
    /** What {@link #holdsBand} answers: a dimension that cannot hold the band, when a test sets it false. */
    boolean holdsTheBand = true;

    static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) y & 0xFFF) << 26 | ((long) z & 0x3FFFFFF);
    }

    long chestsPlaced() {
        return blocks.values().stream().filter(material -> material == SpaceMaterial.LOOT_CHEST).count();
    }

    @Override
    public boolean holdsBand(SlabBand band) {
        return holdsTheBand;
    }

    @Override
    public boolean isResident(int chunkX, int chunkZ) {
        return !nonResident.contains(((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL));
    }

    @Override
    public boolean isAir(int x, int y, int z) {
        return isResident(Math.floorDiv(x, 16), Math.floorDiv(z, 16)) && !blocks.containsKey(key(x, y, z));
    }

    @Override
    public boolean placeIfAir(int x, int y, int z, SpaceMaterial material) {
        if (blocks.containsKey(key(x, y, z))) {
            return false;
        }
        blocks.put(key(x, y, z), material);
        writes++;
        return true;
    }

    @Override
    public void fillLoot(int x, int y, int z, List<LootStack> stacks) {
    }

    @Override
    public boolean isMaterial(int x, int y, int z, SpaceMaterial material) {
        return blocks.get(key(x, y, z)) == material;
    }

    @Override
    public void keepResident(int chunkX, int chunkZ) {
        renewals.merge(((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL), 1, Integer::sum);
    }
}
