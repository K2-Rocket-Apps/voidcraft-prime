package dev.voidcraft.domain.content;

import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.RealizationWorld;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A world in a map. It records every contract violation instead of throwing, so a test can say what a placer
 * did wrong rather than that it crashed: a call into a chunk that is not resident, a write outside the slab, a
 * loot fill on a cell that is not a chest.
 */
final class FakeRealizationWorld implements RealizationWorld {

    final Map<Long, SpaceMaterial> blocks = new HashMap<>();
    final Map<Long, List<LootStack>> loot = new HashMap<>();
    final Set<Long> nonResident = new HashSet<>();
    final List<String> violations = new ArrayList<>();
    final List<long[]> writes = new ArrayList<>();
    final Map<Long, Integer> renewals = new HashMap<>();
    int writesThisTick;
    int maxWritesInOneTick;
    int minY = -64;
    int maxYExclusive = 320;

    /** Make this world a dimension of another height, which a test of the band guard needs. */
    void setRange(int newMinY, int newMaxYExclusive) {
        this.minY = newMinY;
        this.maxYExclusive = newMaxYExclusive;
    }

    @Override
    public boolean holdsBand(SlabBand band) {
        return band.containedIn(minY, maxYExclusive);
    }
    /** A write at this x throws, as a world that has gone wrong would. */
    int failAtX = Integer.MIN_VALUE;
    /** Every write throws while this is set, as a world that has gone wrong for a while would. */
    boolean failWrites;
    /** Keeping one of these chunks resident throws, as a world that has gone wrong for one chunk would. */
    final Set<Long> failKeepAt = new HashSet<>();

    static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) y & 0xFFF) << 26 | ((long) z & 0x3FFFFFF);
    }

    static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    void startTick() {
        writesThisTick = 0;
    }

    void endTick() {
        maxWritesInOneTick = Math.max(maxWritesInOneTick, writesThisTick);
    }

    @Override
    public boolean isResident(int chunkX, int chunkZ) {
        return !nonResident.contains(chunkKey(chunkX, chunkZ));
    }

    @Override
    public boolean isAir(int x, int y, int z) {
        return isResident(Math.floorDiv(x, 16), Math.floorDiv(z, 16)) && y >= minY && y < maxYExclusive
                && !blocks.containsKey(key(x, y, z));
    }

    @Override
    public boolean placeIfAir(int x, int y, int z, SpaceMaterial material) {
        if (failWrites || x == failAtX) {
            throw new IllegalStateException("the world refused a block at " + x + "," + y + "," + z);
        }
        if (!isResident(Math.floorDiv(x, 16), Math.floorDiv(z, 16))) {
            violations.add("write into a chunk that is not resident at " + x + "," + y + "," + z);
            return false;
        }
        if (y < minY || y >= maxYExclusive) {
            violations.add("write outside the slab at " + x + "," + y + "," + z);
            return false;
        }
        if (blocks.containsKey(key(x, y, z))) {
            return false;
        }
        blocks.put(key(x, y, z), material);
        writes.add(new long[] {x, y, z, material.ordinal()});
        writesThisTick++;
        return true;
    }

    @Override
    public void fillLoot(int x, int y, int z, List<LootStack> stacks) {
        if (blocks.get(key(x, y, z)) != SpaceMaterial.LOOT_CHEST) {
            violations.add("loot filled where there is no chest at " + x + "," + y + "," + z);
            return;
        }
        loot.put(key(x, y, z), stacks);
    }

    @Override
    public boolean isMaterial(int x, int y, int z, SpaceMaterial material) {
        return isResident(Math.floorDiv(x, 16), Math.floorDiv(z, 16)) && blocks.get(key(x, y, z)) == material;
    }

    @Override
    public void keepResident(int chunkX, int chunkZ) {
        if (failKeepAt.contains(chunkKey(chunkX, chunkZ))) {
            throw new IllegalStateException("the world refused to keep " + chunkX + "," + chunkZ + " loaded");
        }
        renewals.merge(chunkKey(chunkX, chunkZ), 1, Integer::sum);
    }

    /** A player places a block. */
    void build(int x, int y, int z, SpaceMaterial material) {
        blocks.put(key(x, y, z), material);
    }

    /** A player mines a block. */
    void mine(int x, int y, int z) {
        blocks.remove(key(x, y, z));
        loot.remove(key(x, y, z));
    }

    SpaceMaterial at(int x, int y, int z) {
        return blocks.get(key(x, y, z));
    }
}
