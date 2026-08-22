package dev.voidcraft.replication.sensor;

import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObservationGeometry;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;

/**
 * A target whose every hidden number is a distinctive sentinel, so a leak is an assertion failure.
 *
 * <p>The values are chosen to be unlikely to appear in a payload by coincidence — no zeroes, no
 * small integers that a bucket index or a count could collide with — because the leak sweep works
 * by searching encoded bytes for them.
 */
final class KnowledgeFixtures {

    static final ShipKey TARGET = new ShipKey(4242L);
    static final ShipKey OWN_SHIP = new ShipKey(11L);

    static final long SECRET_FREQUENCY = 0x5EC1_2E7F_9A31_0937L;
    static final long SECRET_REACTOR_OUTPUT = 0x51CE_4B12_77D3_0091L;
    static final long SECRET_CREW = 0x0C4E_11A9_3F52_0071L;
    static final long SECRET_CARGO = 0x0CA6_9012_5D77_0055L;
    static final long SECRET_SUBSYSTEM_HEALTH = 0x5B57_3011_9C64_0640L;
    static final long SECRET_SHIELD_CHARGE = 0x5B1E_1D00_0000_0F17L;

    private KnowledgeFixtures() {
    }

    static ShipTruth truth() {
        return truthOf(TARGET);
    }

    /**
     * The same fully populated truth for any hull, so a scale measurement is a worst case rather
     * than an average over targets that happen to carry nothing.
     */
    static ShipTruth truthOf(ShipKey ship) {
        return ShipTruth.of(ship, new WorldPoint(1234.56, 78.9, -4321.0),
                        new WorldVector(12.5, 0.0, -3.25), 96.0)
                .scalar(KnowledgeField.SHIELD_PRESENCE, 1L, 1L)
                .scalar(KnowledgeField.SHIELD_STRENGTH_BAND, 8421L, 10_000L)
                .scalar(KnowledgeField.HULL_INTEGRITY_BAND, 7331L, 10_000L)
                .scalar(KnowledgeField.WEAPON_PRESENCE, 1L, 1L)
                .scalar(KnowledgeField.WEAPON_CLASS, 3L, 8L)
                .scalar(KnowledgeField.ENGINE_PRESENCE, 1L, 1L)
                .scalar(KnowledgeField.ENGINE_OUTPUT_BAND, 6200L, 10_000L)
                .scalar(KnowledgeField.IFF_RELATION, 2L, 4L)
                .scalar(KnowledgeField.SHIELD_FREQUENCY_EXACT, SECRET_FREQUENCY, Long.MAX_VALUE)
                .scalar(KnowledgeField.SHIELD_REGION_CHARGE, SECRET_SHIELD_CHARGE, Long.MAX_VALUE)
                .scalar(KnowledgeField.REACTOR_OUTPUT_EXACT, SECRET_REACTOR_OUTPUT, Long.MAX_VALUE)
                .scalar(KnowledgeField.CREW_COUNT, SECRET_CREW, Long.MAX_VALUE)
                .scalar(KnowledgeField.CARGO_MANIFEST, SECRET_CARGO, Long.MAX_VALUE)
                .scalar(KnowledgeField.SUBSYSTEM_INVENTORY, 0x50B5_9012_0000_0011L, Long.MAX_VALUE)
                .scalar(KnowledgeField.SUBSYSTEM_HEALTH, SECRET_SUBSYSTEM_HEALTH, Long.MAX_VALUE)
                .scalar(KnowledgeField.POWER_TOPOLOGY, 0x0B0E_7712_0000_0021L, Long.MAX_VALUE)
                .vector(KnowledgeField.SUBSYSTEM_CELLS, 0x0CE1_1000_0000_0013L, 5L, -7L)
                .vector(KnowledgeField.WEAPON_MOUNT_CELLS, 0x0B0A_2000_0000_0022L, 1L, 3L)
                .vector(KnowledgeField.STRUCTURAL_WEAKNESS, 0x0EA0_3000_0000_0031L, -2L, 9L)
                .vector(KnowledgeField.INTERNAL_LAYOUT, 0x1A70_4000_0000_0041L, 6L, 6L)
                .build();
    }

    /** Every hidden number a shallow or unentitled observer must never receive. */
    static long[] secrets() {
        return new long[] {
            SECRET_FREQUENCY,
            SECRET_REACTOR_OUTPUT,
            SECRET_CREW,
            SECRET_CARGO,
            SECRET_SUBSYSTEM_HEALTH,
            SECRET_SHIELD_CHARGE,
            0x50B5_9012_0000_0011L,
            0x0B0E_7712_0000_0021L,
            0x0CE1_1000_0000_0013L,
            0x0B0A_2000_0000_0022L,
            0x0EA0_3000_0000_0031L,
            0x1A70_4000_0000_0041L,
            TARGET.value()};
    }

    static ObservationGeometry geometry() {
        return new ObservationGeometry(1500.0, 210.0, true);
    }

    static ContactEstimate estimate() {
        return new ContactEstimate(new WorldPoint(1234.56, 78.9, -4321.0),
                new WorldVector(12.5, 0.0, -3.25), 4.0, 0.5, 96.0);
    }

    static ObserverContext observer(long id, StationRole role) {
        return ObserverContext.seated(new ObserverId(id), new ActorKey(id), OWN_SHIP, role, 0L,
                StationPermissions.standard(), SharePolicy.CREW);
    }

    static ObserverContext science(long id) {
        return observer(id, StationRoles.SCIENCE);
    }

    static ObserverContext tactical(long id) {
        return observer(id, StationRoles.TACTICAL);
    }

    static ObserverContext helm(long id) {
        return observer(id, StationRoles.HELM);
    }

    static Observation observation(ObserverContext observer, ScanTier tier, long tick) {
        return observation(observer, TARGET, tier, tick);
    }

    static Observation observation(
            ObserverContext observer, ShipKey target, ScanTier tier, long tick) {
        return Observation.genuine(
                target,
                tier,
                Confidence.FULL,
                estimate(),
                Provenance.OWN_SENSORS,
                TruthReduction.reduce(truthOf(target), estimate(), geometry(), tier,
                        observer.grants()),
                new TickStamp(tick));
    }
}
