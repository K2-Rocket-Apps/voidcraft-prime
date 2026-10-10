package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A derelict: the station of the same seed and radius, wrecked.
 *
 * <p>An arc of the ring, 25 to 60 degrees, is gone; one spoke is torn off and leaves open stumps; three to five
 * spheres of radius 2 to 5 are blasted out of the hull, the first through the hub; 7 percent of the plates are
 * missing and 20 percent are burnt to slag; the windows are gone and 85 percent of the lights are dead plate.
 * One to three chests of salvage ({@link LootTable}) stand on the ring's surviving floor.
 *
 * <p>Every part of the damage is drawn from the seed, so a wreck is a pure function like a station.
 */
public final class DerelictBlueprint implements StructureBlueprint {

    /** One chest: where it stands and what it holds. */
    public record Chest(int dx, int dy, int dz, List<LootStack> stacks) {

        public Chest {
            stacks = List.copyOf(stacks);
        }
    }

    private static final double MISSING_PLATE = 0.07;
    private static final double SLAG_PLATE = 0.20;
    private static final double MISSING_RIB = 0.04;
    private static final double MISSING_FLOOR = 0.10;
    private static final double LIGHT_SURVIVES = 0.15;

    private final StationDesign design;
    private final long damageSeed;
    private final double gapStart;
    private final double gapWidth;
    private final int removedSpoke;
    private final int[][] breaches;
    private final List<Chest> chests;
    private final Map<Long, Chest> chestAt = new HashMap<>();

    /**
     * @param seed the object's seed
     * @param radius the radius, from 16 m to ContentType.MAX_RADIUS_METRES
     * @throws IllegalArgumentException when the radius is out of range
     */
    public DerelictBlueprint(long seed, long radius) {
        this.design = new StationDesign(seed, radius);
        this.damageSeed = ContentRandom.mix(seed ^ 0x4001L);
        this.gapStart = 2.0 * Math.PI * unit(1);
        this.gapWidth = Math.toRadians(25.0 + 35.0 * unit(2));
        this.removedSpoke = (int) (unit(3) * design.spokeCount());
        int count = 3 + (int) (unit(4) * 3);
        this.breaches = new int[count][4];
        for (int i = 0; i < count; i++) {
            int size = 2 + (int) (unit(10 + 5L * i) * 4);
            int x;
            int y;
            int z;
            if (i == 0) {
                double a = 2.0 * Math.PI * unit(11);
                double lift = (unit(12) - 0.5) * 1.2;
                double flat = Math.sqrt(Math.max(0.0, 1.0 - lift * lift));
                x = (int) Math.round(design.hubRadius() * flat * StrictMath.cos(a));
                y = (int) Math.round(design.hubRadius() * lift);
                z = (int) Math.round(design.hubRadius() * flat * StrictMath.sin(a));
            } else {
                double a = 2.0 * Math.PI * unit(10 + 5L * i + 1);
                x = (int) Math.round(design.ringRadius() * StrictMath.cos(a));
                y = (int) Math.round((unit(10 + 5L * i + 2) - 0.5) * 4.0);
                z = (int) Math.round(design.ringRadius() * StrictMath.sin(a));
            }
            breaches[i] = new int[] {x, y, z, size};
        }
        this.chests = placeChests(seed);
        for (Chest chest : chests) {
            chestAt.put(key(chest.dx(), chest.dy(), chest.dz()), chest);
        }
    }

    /** @return the chests, in a fixed order */
    public List<Chest> chests() {
        return chests;
    }

    @Override
    public BlockBox bounds() {
        return design.bounds();
    }

    @Override
    public Optional<SpaceMaterial> materialAt(int dx, int dy, int dz) {
        if (!design.bounds().contains(dx, dy, dz)) {
            return Optional.empty();
        }
        if (chestAt.containsKey(key(dx, dy, dz))) {
            return StructureBlueprint.some(SpaceMaterial.LOOT_CHEST);
        }
        return damaged(dx, dy, dz);
    }

    @Override
    public Optional<List<LootStack>> lootAt(int dx, int dy, int dz) {
        Chest chest = chestAt.get(key(dx, dy, dz));
        return chest == null ? Optional.empty() : Optional.of(chest.stacks());
    }

    private Optional<SpaceMaterial> damaged(int dx, int dy, int dz) {
        int cell = design.classify(dx, dy, dz);
        if (cell == StationDesign.NONE || breached(dx, dy, dz)) {
            return Optional.empty();
        }
        int part = StationDesign.part(cell);
        if (part == StationDesign.RING && inGap(dx, dz)) {
            return Optional.empty();
        }
        if (part == StationDesign.SPOKE && StationDesign.spoke(cell) == removedSpoke) {
            return Optional.empty();
        }
        double roll = Noise.cell(damageSeed, dx, dy, dz);
        switch (StationDesign.piece(cell)) {
            case StationDesign.WINDOW:
                return Optional.empty();
            case StationDesign.LIGHT:
                return StructureBlueprint.some(roll < LIGHT_SURVIVES ? SpaceMaterial.HULL_LIGHT
                        : SpaceMaterial.HULL_PLATE);
            case StationDesign.RIB:
                return roll < MISSING_RIB ? Optional.empty() : StructureBlueprint.some(SpaceMaterial.HULL_RIB);
            case StationDesign.WALKWAY:
                return roll < MISSING_FLOOR ? Optional.empty() : StructureBlueprint.some(SpaceMaterial.WALKWAY);
            default:
                if (roll < MISSING_PLATE) {
                    return Optional.empty();
                }
                return StructureBlueprint.some(roll < MISSING_PLATE + SLAG_PLATE ? SpaceMaterial.SLAG
                        : SpaceMaterial.HULL_PLATE);
        }
    }

    private boolean breached(int dx, int dy, int dz) {
        for (int[] breach : breaches) {
            int x = dx - breach[0];
            int y = dy - breach[1];
            int z = dz - breach[2];
            if (x * x + y * y + z * z <= breach[3] * breach[3]) {
                return true;
            }
        }
        return false;
    }

    private boolean inGap(int dx, int dz) {
        double offset = StationDesign.angle(dx, dz) - gapStart;
        double wrapped = offset - 2.0 * Math.PI * Math.floor(offset / (2.0 * Math.PI));
        return wrapped < gapWidth;
    }

    /**
     * One to three chests on the ring's floor: a cell of the ring's centreline that is empty air over a floor
     * cell that survived, found by walking candidate angles from the seed and then, if too few were found, one
     * degree at a time.
     */
    private List<Chest> placeChests(long seed) {
        int wanted = 1 + (int) (unit(30) * 3);
        List<Chest> found = new ArrayList<>(wanted);
        for (int attempt = 0; attempt < 400 && found.size() < wanted; attempt++) {
            double a = attempt < 40 ? 2.0 * Math.PI * unit(40 + attempt)
                    : Math.toRadians(attempt - 40);
            int x = (int) Math.round(design.ringRadius() * StrictMath.cos(a));
            int z = (int) Math.round(design.ringRadius() * StrictMath.sin(a));
            boolean taken = false;
            for (Chest chest : found) {
                if (Math.abs(chest.dx() - x) + Math.abs(chest.dz() - z) < 6) {
                    taken = true;
                    break;
                }
            }
            if (!taken && design.inRing(x, -1, z) && Math.abs(design.ringOffset(x, z)) <= 1
                    && damaged(x, -1, z).isEmpty() && damaged(x, -2, z).isPresent()
                    && design.classify(x, -1, z) == StationDesign.NONE) {
                found.add(new Chest(x, -1, z, LootTable.stacksFor(seed, found.size())));
            }
        }
        if (found.isEmpty()) {
            throw new IllegalStateException("no floor survived to hold a chest");
        }
        return List.copyOf(found);
    }

    private double unit(long stream) {
        return ContentRandom.unit(ContentRandom.mix(damageSeed + 0x9E3779B97F4A7C15L * stream));
    }

    private static long key(int dx, int dy, int dz) {
        return ((long) dx & 0x1FFFFF) << 42 | ((long) dy & 0x1FFFFF) << 21 | ((long) dz & 0x1FFFFF);
    }
}
