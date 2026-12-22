package dev.voidcraft.adapter.fabric.gravity;

import dev.voidcraft.model.planet.PlanetGravity;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * ADR-0176 D6: what a world does to the pull on an entity. Living entities read it from {@code travel}; everything
 * else that falls (dropped items, arrows, TNT, falling blocks, boats, minecarts, experience, thrown potions) reads it
 * from the mixins beside {@code LivingEntityPlanetGravityMixin}.
 *
 * <p>The factor is 1 in every world that is not a planet surface, so nothing changes there, {@code voidcraft:space}
 * included. A world's answer never changes, so it is looked up once: an item asks every tick.
 */
public final class PlanetEntityGravity {

    private static final Map<ResourceKey<Level>, Double> FACTORS = new ConcurrentHashMap<>();

    private PlanetEntityGravity() {
    }

    /**
     * @param level the world the entity is in, on either side
     * @return the pull there, relative to the Overworld's
     */
    public static double factor(Level level) {
        return FACTORS.computeIfAbsent(level.dimension(), key -> PlanetGravity.factor(
                new DimensionKey(key.location().getNamespace(), key.location().getPath())));
    }
}
