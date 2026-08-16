package dev.voidcraft.model.damage;

/**
 * Authoritative pipeline stages. P7 owns every stage except {@link #MUTATION_COMMIT}
 * and {@link #TOPOLOGY_INVALIDATION}, which run in P8 after the plan is committed.
 */
public enum DamageStage {
    WEAPON_PROJECTILE,
    SHIELD_RESOLUTION,
    BYPASS,
    MATERIAL_ARMOR,
    PENETRATION,
    BLOCK_COMPONENT,
    SECONDARY_EXPLOSION,
    MUTATION_COMMIT,
    TOPOLOGY_INVALIDATION,
    CAUSAL_FEEDBACK
}
