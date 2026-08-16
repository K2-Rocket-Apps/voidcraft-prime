package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.SecondaryBlast;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/**
 * The shared hull, catalog, and pipeline every Issue #23 domain suite builds on.
 *
 * <p>The material table is deliberately tiny and its numbers are chosen so that every golden case
 * has an exact, hand-computable answer rather than a bound.
 */
final class DamageFixture {

    /** integrity 1, toughness 1, no armor: one energy destroys it and the rest continues. */
    static final BlockTypeId THIN = new BlockTypeId("voidcraft", "thin_plate");

    /** integrity 8, toughness 4, armor 10: destroy cost 42, bounces anything at or under 10. */
    static final BlockTypeId THICK = new BlockTypeId("voidcraft", "thick_armor");

    /** integrity 2, toughness 1, no armor. */
    static final BlockTypeId INNER = new BlockTypeId("voidcraft", "inner_foam");

    /** integrity 1, toughness 1, destroyed into a solid remnant rather than into air. */
    static final BlockTypeId SLAGGING = new BlockTypeId("voidcraft", "slagging_plate");

    /** The solid remnant SLAGGING leaves behind. */
    static final BlockTypeId SLAG = new BlockTypeId("voidcraft", "slag");

    /** integrity 1, toughness 1, proposes a radius-2, 12-energy follow-up when destroyed. */
    static final BlockTypeId ORDNANCE = new BlockTypeId("voidcraft", "ordnance");

    private DamageFixture() {
    }

    static MaterialCatalog catalog() {
        MaterialCatalog catalog = new MaterialCatalog();
        catalog.register(THIN,
                new MaterialProfile(new MaterialId("voidcraft", "thin"), 1, 1, 0, BlockTypeId.AIR));
        catalog.register(THICK,
                new MaterialProfile(new MaterialId("voidcraft", "thick"), 8, 4, 10, BlockTypeId.AIR));
        catalog.register(INNER,
                new MaterialProfile(new MaterialId("voidcraft", "inner"), 2, 1, 0, BlockTypeId.AIR));
        catalog.register(SLAGGING,
                new MaterialProfile(new MaterialId("voidcraft", "slagging"), 1, 1, 0, SLAG));
        catalog.register(SLAG,
                new MaterialProfile(new MaterialId("voidcraft", "slag"), 4, 4, 0, BlockTypeId.AIR));
        catalog.register(ORDNANCE, new MaterialProfile(
                new MaterialId("voidcraft", "ordnance"), 1, 1, 0, BlockTypeId.AIR,
                new SecondaryBlast(2, 12)));
        return catalog;
    }

    static ShipFrame identityFrame() {
        return new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0);
    }

    static Fixture tierS() {
        return of(new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL),
                DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL, Optional.empty());
    }

    static Fixture withProtection(ProtectionPolicy protection) {
        return of(new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL),
                DamageConfig.defaults(DamageTier.S), protection, Optional.empty());
    }

    static Fixture withJournal(BoundedCausalJournal journal) {
        return of(new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL),
                DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL, Optional.of(journal));
    }

    static Fixture of(
            ShipHandle handle,
            DamageConfig config,
            ProtectionPolicy protection,
            Optional<BoundedCausalJournal> journal) {
        DamageHull hull = new DamageHull(handle);
        DamageWorkBudget server = new DamageWorkBudget(config);
        DamagePipeline pipeline =
                new DamagePipeline(hull, catalog(), config, protection, server, journal);
        pipeline.bindFrame(handle, 1L, identityFrame());
        pipeline.beginTick(new TickStamp(1L));
        return new Fixture(handle, hull, pipeline, new DamageCommands(pipeline), server);
    }

    static DamageHit ray(ShipHandle ship, long sequence, WorldPoint impact, int energy) {
        return new DamageHit(ship, 1L, impact, Optional.empty(), energy, 0, 0,
                DamageKind.RAY, 0, "golden-" + sequence, sequence);
    }

    static DamageHit ray(
            ShipHandle ship, long sequence, WorldPoint impact, WorldVector incoming, int energy) {
        return new DamageHit(ship, 1L, impact, Optional.of(incoming), energy, 0, 0,
                DamageKind.RAY, 0, "golden-" + sequence, sequence);
    }

    static DamageHit blast(ShipHandle ship, long sequence, WorldPoint impact, int energy, int radius) {
        return new DamageHit(ship, 1L, impact, Optional.empty(), energy, 0, 0,
                DamageKind.BLAST, radius, "blast-" + sequence, sequence);
    }

    record Fixture(
            ShipHandle handle,
            DamageHull hull,
            DamagePipeline pipeline,
            DamageCommands commands,
            DamageWorkBudget server) {
    }
}
