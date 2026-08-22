package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;

/**
 * Shared fixtures for the knowledge tests.
 *
 * <p>Every truth value here is a distinctive sentinel. The leak tests search payloads for these
 * exact numbers, so a value that reached a client it should not have is a failing assertion rather
 * than something a reviewer has to notice.
 */
final class SensorFixtures {

    static final ShipKey TARGET = new ShipKey(4242L);
    static final ShipKey OWN_SHIP = new ShipKey(11L);
    static final ShipKey ALLIED_SHIP = new ShipKey(12L);

    /** The exact shield modulation frequency. Only a deep Science scan may ever see it. */
    static final long SECRET_FREQUENCY = 937L;

    /** The exact reactor output. */
    static final long SECRET_REACTOR_OUTPUT = 8_675_309L;

    /** The exact crew count. */
    static final long SECRET_CREW = 314L;

    /** The exact shield charge of one region, and the bank maximum it is bucketed against. */
    static final long SECRET_SHIELD_CHARGE = 8421L;
    static final long SHIELD_SCALE = 10_000L;

    /** The exact hull integrity, and its scale. */
    static final long SECRET_HULL = 7331L;
    static final long HULL_SCALE = 10_000L;

    private SensorFixtures() {
    }

    static ShipTruth truth() {
        return ShipTruth.of(TARGET, new WorldPoint(1234.56, 78.9, -4321.0),
                        new WorldVector(12.5, 0.0, -3.25), 96.0)
                .scalar(KnowledgeField.SHIELD_PRESENCE, 1L, 1L)
                .scalar(KnowledgeField.SHIELD_STRENGTH_BAND, SECRET_SHIELD_CHARGE, SHIELD_SCALE)
                .scalar(KnowledgeField.HULL_INTEGRITY_BAND, SECRET_HULL, HULL_SCALE)
                .scalar(KnowledgeField.WEAPON_PRESENCE, 1L, 1L)
                .scalar(KnowledgeField.WEAPON_CLASS, 3L, 8L)
                .scalar(KnowledgeField.ENGINE_PRESENCE, 1L, 1L)
                .scalar(KnowledgeField.ENGINE_OUTPUT_BAND, 6200L, 10_000L)
                .scalar(KnowledgeField.IFF_RELATION, 2L, 4L)
                .scalar(KnowledgeField.SHIELD_FREQUENCY_EXACT, SECRET_FREQUENCY, 1024L)
                .scalar(KnowledgeField.SHIELD_REGION_CHARGE, SECRET_SHIELD_CHARGE, SHIELD_SCALE)
                .scalar(KnowledgeField.REACTOR_OUTPUT_EXACT, SECRET_REACTOR_OUTPUT, 10_000_000L)
                .scalar(KnowledgeField.CREW_COUNT, SECRET_CREW, 1024L)
                .scalar(KnowledgeField.CARGO_MANIFEST, 55L, 256L)
                .scalar(KnowledgeField.SUBSYSTEM_INVENTORY, 17L, 256L)
                .scalar(KnowledgeField.SUBSYSTEM_HEALTH, 640L, 1000L)
                .scalar(KnowledgeField.POWER_TOPOLOGY, 21L, 64L)
                .vector(KnowledgeField.SUBSYSTEM_CELLS, 13L, 5L, -7L)
                .vector(KnowledgeField.WEAPON_MOUNT_CELLS, 22L, 1L, 3L)
                .vector(KnowledgeField.STRUCTURAL_WEAKNESS, 31L, -2L, 9L)
                .vector(KnowledgeField.INTERNAL_LAYOUT, 41L, 6L, 6L)
                .build();
    }

    static ObservationGeometry geometry() {
        return new ObservationGeometry(1500.0, 210.0, true);
    }

    static ContactEstimate estimate() {
        return new ContactEstimate(new WorldPoint(1234.56, 78.9, -4321.0),
                new WorldVector(12.5, 0.0, -3.25), 4.0, 0.5, 96.0);
    }

    static ObserverContext observer(long id, ShipKey ship, StationRole role, long alliance) {
        return ObserverContext.seated(new ObserverId(id), new ActorKey(id), ship, role, alliance,
                StationPermissions.standard(), SharePolicy.CREW);
    }

    static ObserverContext science(long id) {
        return observer(id, OWN_SHIP, StationRoles.SCIENCE, 0L);
    }

    static ObserverContext tactical(long id) {
        return observer(id, OWN_SHIP, StationRoles.TACTICAL, 0L);
    }

    static ObserverContext helm(long id) {
        return observer(id, OWN_SHIP, StationRoles.HELM, 0L);
    }
}
