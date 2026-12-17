package dev.voidcraft.model.collision;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * One independently switchable collision behaviour (Issue #660, master plan section 15.5). Every gate is off until the
 * issue that implements it lands and the owner enables it; turning one on in configuration before then is refused by
 * name.
 *
 * <p>{@link #IMPLEMENTED} is the single place an implementing issue records that its behaviour exists: ship against
 * terrain (B4 #651), ship against ship (C2 #669), scrapes against terrain (C9 #676), structural shock (D3 #679), crew
 * effects (D5 #681) and kinetic shields (C5 #672), plus opt-in world damage (B9 #667).
 */
public enum CollisionGate {
    /** A ship against world blocks: crush damage to the hull (B4 #651, B9 #667). */
    SHIP_TERRAIN_DAMAGE("shipTerrainDamage", "B4 #651"),
    /** A ship against a ship: coupled crush damage to both (C2 #669). */
    SHIP_SHIP_DAMAGE("shipShipDamage", "C2 #669"),
    /** The world's blocks removed by a crash (B9 #667). */
    TERRAIN_DEFORMATION("terrainDeformation", "B9 #667"),
    /** Bodies against shield bubbles (C5 #672). */
    KINETIC_SHIELDS("kineticShields", "C5 #672"),
    /** Shield bubble against shield bubble (C6 #673). */
    SHIELD_ON_SHIELD("shieldOnShield", "C6 #673"),
    /** Scrapes and glancing blows (C9 #676). */
    SCRAPE_DAMAGE("scrapeDamage", "C9 #676"),
    /** Structural shock to components (D3 #679). */
    STRUCTURAL_SHOCK("structuralShock", "D3 #679"),
    /** Acceleration effects on crew (D5 #681). */
    CREW_EFFECTS("crewEffects", "D5 #681"),
    /** Collision effects: particles, sound, shake (E1 #683). */
    COLLISION_VFX("collisionVfx", "E1 #683");

    /**
     * The gates whose behaviour exists in this build. An implementing issue adds its gate here in the same change that
     * lands the behaviour.
     */
    public static final Set<CollisionGate> IMPLEMENTED = Set.of(SHIP_TERRAIN_DAMAGE, SHIP_SHIP_DAMAGE, SCRAPE_DAMAGE,
            STRUCTURAL_SHOCK, CREW_EFFECTS, KINETIC_SHIELDS, TERRAIN_DEFORMATION);

    private static final Map<String, CollisionGate> BY_KEY = index();

    private final String key;
    private final String owner;

    CollisionGate(String key, String owner) {
        this.key = key;
        this.owner = owner;
    }

    /** @return the name used in the config file and in output, for example {@code shipTerrainDamage} */
    public String key() {
        return key;
    }

    /** @return the issue that implements this behaviour */
    public String owner() {
        return owner;
    }

    /**
     * @param key a gate's config name
     * @return the gate, or empty
     */
    public static Optional<CollisionGate> byKey(String key) {
        return Optional.ofNullable(BY_KEY.get(key));
    }

    private static Map<String, CollisionGate> index() {
        Map<String, CollisionGate> map = new TreeMap<>();
        for (CollisionGate gate : values()) {
            map.put(gate.key, gate);
        }
        return Map.copyOf(map);
    }
}
