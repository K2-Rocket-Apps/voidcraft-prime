package dev.voidcraft.domain.space;

/**
 * The bounds on the celestial registry (ADR-0025 D5).
 *
 * <p>Every one of these turns "how big can this get?" from a question into an answer. ADR-0003
 * budgets memory per subsystem; a registry with no cap would spend an unknown share of it and
 * would only reveal that on a server with a lot of content.
 *
 * @param maxSystems how many systems the registry may hold
 * @param maxBodies how many bodies the registry may hold in total
 * @param maxOrbitDepth the deepest parent chain, which is what bounds one ephemeris evaluation
 */
public record RegistryLimits(int maxSystems, int maxBodies, int maxOrbitDepth) {

    /** The deepest chain any configuration may allow. Star, planet, moon, sub-moon is four. */
    public static final int MAX_ORBIT_DEPTH = 8;

    public RegistryLimits {
        if (maxSystems < 1) {
            throw new IllegalArgumentException("maxSystems must be positive, got " + maxSystems);
        }
        if (maxBodies < 1) {
            throw new IllegalArgumentException("maxBodies must be positive, got " + maxBodies);
        }
        if (maxOrbitDepth < 1 || maxOrbitDepth > MAX_ORBIT_DEPTH) {
            throw new IllegalArgumentException(
                    "maxOrbitDepth must be in [1, " + MAX_ORBIT_DEPTH + "], got " + maxOrbitDepth);
        }
    }

    /**
     * The production limits: 512 systems, 8192 bodies, chains at most four deep.
     *
     * @return the standard limits
     */
    public static RegistryLimits standard() {
        return new RegistryLimits(512, 8_192, 4);
    }
}
