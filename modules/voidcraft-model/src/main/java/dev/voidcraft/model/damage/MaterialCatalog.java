package dev.voidcraft.model.damage;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Maps a {@link BlockTypeId} to a {@link MaterialProfile}.
 *
 * <p>Unknown types receive {@link #DEFAULT} rather than Minecraft block hardness. Inventing a
 * hardness from the engine would make the Ship API decide a gameplay question, which ADR-0006
 * forbids. A later content issue registers real plates; this catalog starts with the default
 * and whatever the caller adds.
 */
public final class MaterialCatalog {

    /** Conservative unknown-block profile: one hit point, no armor, remnant air. */
    public static final MaterialProfile DEFAULT = new MaterialProfile(
            new MaterialId("voidcraft", "default"), 1, 1, 0, BlockTypeId.AIR);

    private final Map<BlockTypeId, MaterialProfile> byType = new LinkedHashMap<>();
    private final Set<BlockTypeId> passThrough = new LinkedHashSet<>();
    private final MaterialProfile unknown;

    /** An empty catalog that answers {@link #DEFAULT} for every unregistered type. */
    public MaterialCatalog() {
        this(DEFAULT);
    }

    /**
     * @param unknown the profile used when a type has not been registered
     */
    public MaterialCatalog(MaterialProfile unknown) {
        this.unknown = Objects.requireNonNull(unknown, "unknown");
    }

    /**
     * Registers a type. A second registration for the same type is a caller defect.
     *
     * @param type the block type
     * @param profile the material
     */
    public void register(BlockTypeId type, MaterialProfile profile) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(profile, "profile");
        if (passThrough.contains(type)) {
            throw new IllegalArgumentException("pass-through type " + type + " cannot have a material");
        }
        MaterialProfile previous = byType.putIfAbsent(type, profile);
        if (previous != null) {
            throw new IllegalArgumentException("duplicate material for " + type);
        }
    }

    /**
     * Registers a type a hit passes straight through: the damage walk neither spends energy on it
     * nor destroys it, as if its cell were empty. An emergency breach field (ADR-0148) is one: the
     * energy it absorbs is taken from its own integrity before the walk, so the walk must treat its
     * cells as the hole they are. Water, lava and fire ({@code OpenCells}) are the others. A type
     * may not be both a material and pass-through.
     *
     * @param type the block type
     */
    public void registerPassThrough(BlockTypeId type) {
        Objects.requireNonNull(type, "type");
        if (type.equals(BlockTypeId.AIR) || byType.containsKey(type) || !passThrough.add(type)) {
            throw new IllegalArgumentException("duplicate or invalid pass-through type " + type);
        }
    }

    /**
     * Whether a hit passes straight through a type.
     *
     * @param type the block type
     * @return true for a type registered with {@link #registerPassThrough}
     */
    public boolean passesThrough(BlockTypeId type) {
        return passThrough.contains(Objects.requireNonNull(type, "type"));
    }

    /**
     * The profile for a type, or the unknown default.
     *
     * @param type the block type
     * @return the registered or default profile
     */
    public MaterialProfile profileOf(BlockTypeId type) {
        Objects.requireNonNull(type, "type");
        if (type.equals(BlockTypeId.AIR)) {
            throw new IllegalArgumentException("air has no material; skip empty cells");
        }
        return byType.getOrDefault(type, unknown);
    }

    /**
     * The profile used for unregistered types.
     *
     * @return the unknown profile
     */
    public MaterialProfile unknown() {
        return unknown;
    }

    /**
     * How many types this catalog has an explicit row for.
     *
     * @return the registration count
     */
    public int size() {
        return byType.size();
    }
}
