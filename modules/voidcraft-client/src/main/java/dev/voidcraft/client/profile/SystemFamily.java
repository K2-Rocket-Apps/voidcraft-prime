package dev.voidcraft.client.profile;

import dev.voidcraft.model.profile.TickWork;

/** The groups the overlay can fold systems into. Every {@link TickWork} belongs to exactly one. */
public enum SystemFamily {
    FLIGHT, POWER, SENSORS, COLLISIONS, SHIELDS, WEAPONS, DAMAGE, AIR, CREW, SPACE, ENGINE, NETWORK, SAVING, SESSION;

    /** An exhaustive switch: a new {@link TickWork} does not compile until it is given a family. */
    public static SystemFamily of(TickWork work) {
        return switch (work) {
            case HELM, PROPULSION, COURSE_KEEPER, WARP, TRACTORS, GRAVITY, NAVIGATION -> FLIGHT;
            case POWER_TOPOLOGY, POWER, THERMAL -> POWER;
            case SENSORS, LOCKS, IFF, EWAR, DECOYS, INTERFERENCE, SILHOUETTES -> SENSORS;
            case COLLISION_INGEST, COLLISIONS, SURFACE_INDEX, EXTERIOR_SCAN -> COLLISIONS;
            case SHIELDS, HULL_FIELDS -> SHIELDS;
            case WEAPONS, ARMORY, LAUNCHERS, POINT_DEFENSE, MAGAZINES, PERSONAL_WEAPONS, PROJECTILES, NULLSTAR,
                    FIRE_RESULTS, RETURN_FIRE, ENGAGE_ALL -> WEAPONS;
            case DAMAGE, REPAIR, CREW_JOLTS -> DAMAGE;
            case ATMOSPHERE_TOPOLOGY, ATMOSPHERE, DECOMPRESSION, LIFE_SUPPORT, AIRLOCKS, DOORS, HAZARDS -> AIR;
            case STATIONS, SEATS, CREW, COMPUTER, AUTOMATION, TRANSPORTER, BEACONS, DRONES, HANGARS -> CREW;
            case SPACE, PLANETS, ENVIRONMENT, REMOTE_TERRAIN, FAR_HULLS, FAR_HULL_GALLERY -> SPACE;
            case LIFECYCLE, SCHEDULER, STRUCTURE, PHYSICS_INGEST, PHYSICS_PUBLISH, VESSELS, SPAWNING, OWNERSHIP,
                    SHIP_ENGINE -> ENGINE;
            case DEFENSE_NETWORK, DRONE_NETWORK, GAS_NETWORK, SCIENCE_NETWORK, BRIDGE_NETWORK, ALERT_NETWORK,
                    TACTICAL_NETWORK, EFFECTS_NETWORK, VISUALS, COMBAT_STATUS -> NETWORK;
            case SAVED_STATE, PERSISTENCE, DAMAGE_SAVE, POWER_SAVE, CREW_SAVE -> SAVING;
            case SCENARIO, MATCH, DIAGNOSTICS -> SESSION;
        };
    }
}
