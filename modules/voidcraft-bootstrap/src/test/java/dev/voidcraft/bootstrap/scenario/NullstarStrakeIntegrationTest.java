package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.hullfield.ExteriorShell;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.ship.ShipSegmentSweep;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarLedger.Bucket;
import dev.voidcraft.model.weapon.NullstarTuning;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A capital Nullstar against a real spawned USS Strake on the production composition (ADR-0151): her own shield
 * bank, her own hull-polarization emitters and her own plating, every spend made by the damage engine and booked
 * in the detonation's ledger. The round is handed to the detonation where {@code ProjectileSystem} would hand it:
 * on her bubble when a face holds, else on her starboard plating.
 */
class NullstarStrakeIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a571");
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);

    private static final class Rig {
        final ScenarioHarness harness = new ScenarioHarness(dev.voidcraft.application.damage.UnclaimedShips.OPEN);
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        final ShipKey ship;
        final Map<BlockCell, BlockTypeId> built;

        Rig() {
            harness.spawns = spawns;
            harness.step(null);
            List<String> told = spawns.spawn("strake", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
            int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
            run(8_000, () -> spawns.built(number));
            assertTrue(spawns.built(number), "the Strake was built: " + spawns.spawned());
            ship = spawns.ship(number).orElseThrow().key();
            run(400, () -> harness.hullShells.shell(ship).isPresent());
            built = Map.copyOf(harness.world.placedBlocks(ship));
        }

        void run(int ticks, BooleanSupplier until) {
            for (int i = 0; i < ticks && !until.getAsBoolean(); i++) {
                harness.step(null);
            }
        }

        ShipHandle handle() {
            return harness.world.handleOf(ship);
        }

        void lowerShields() {
            harness.shieldPower.setEnabled(ShieldCommandOrigin.SERVER, handle(), false);
            harness.step(null);
        }

        void polarize() {
            assertTrue(harness.hullFields.setPolarization(handle(), true, harness.tick()).applied());
            run(1_200, () -> harness.hullFields.report(ship).orElseThrow().sections().values().stream()
                    .allMatch(s -> s.state() == SectionState.ACTIVE && s.charge() >= s.capacity() - 1));
        }

        /** The middle of her starboard plating, as the round meets it from 200 m out. */
        NullstarLedger.Snapshot fire(long round) {
            ExteriorShell shell = harness.hullShells.shell(ship).orElseThrow();
            ModelVector out = ShieldRegion.STARBOARD.outwardAxis();
            BlockCell aim = shell.cells().stream()
                    .filter(cell -> shell.sectionOf(cell) == ShieldRegion.STARBOARD)
                    .max(Comparator.comparingDouble((BlockCell c) -> c.x() * out.x() + c.y() * out.y()
                            + c.z() * out.z()).thenComparingDouble(c -> -Math.abs(c.y() - 6) - Math.abs(c.z())))
                    .orElseThrow();
            ShipFrame frame = harness.world.frameOf(ship);
            ModelPoint target = new ModelPoint(aim.x() + 0.5, aim.y() + 0.5, aim.z() + 0.5);
            WorldPoint from = frame.toWorld(target.plus(out.scaled(200)));
            WorldPoint to = frame.toWorld(target);
            Optional<ShipSegmentSweep.FieldContact> field = ShipSegmentSweep.firstField(harness.world.locator(),
                    harness.world.state(), harness.shields.fieldLookup(), FakeShipWorld.OVERWORLD, from, to,
                    key -> key.equals(ship));
            WorldPoint contact = field.filter(ShipSegmentSweep.FieldContact::holding)
                    .map(f -> f.strikePoint(from, to))
                    .orElseGet(() -> frame.toWorld(target.plus(out.scaled(0.5))));
            WorldVector velocity = frame.toWorld(out.scaled(-1.5));
            ProjectileKey key = new ProjectileKey(round);

            harness.nullstar.onContact(key, ComponentGrade.STRATEGIC,
                    NullstarTuning.of(ComponentGrade.STRATEGIC).budget(),
                    FakeShipWorld.OVERWORLD, contact, velocity, Optional.of(handle()),
                    // Her claim refuses an anonymous attacker; the harness fires as HullDefenseIntegrationTest does.
                    Optional.of(dev.voidcraft.model.damage.DamageProvenance.automation(
                            dev.voidcraft.model.actor.ActorKeys.fromUuid(PLAYER), ship)),
                    harness.tick());
            run(1_000, () -> harness.nullstar.activeDetonations() == 0 && harness.nullstarWaves.activeWaves() == 0);
            assertEquals(0, harness.nullstar.activeDetonations(), "the detonation closed its books");
            NullstarLedger.Snapshot books = harness.nullstar.ledger(key).orElseThrow().snapshot();
            assertTrue(books.balanced(), "balanced: " + books);
            assertEquals(0, books.inFlight());
            assertEquals(0, books.pool());
            return books;
        }

        /** Cells she was built with that are now open or held only by a breach field. */
        int destroyed() {
            Map<BlockCell, BlockTypeId> now = harness.world.placedBlocks(ship);
            int count = 0;
            for (BlockCell cell : built.keySet()) {
                BlockTypeId type = now.get(cell);
                if (type == null || type.equals(BlockTypeId.AIR)
                        || type.equals(dev.voidcraft.domain.hullfield.HullFieldTypes.BREACH_FIELD_BLOCK)) {
                    count++;
                }
            }
            return count;
        }
    }

    @Test
    @DisplayName("shields down: the 250,000 EU strategic round (ADR-0174 D6: the old capital round) guts a large"
            + " share of the Strake, every EU on her or booked")
    void shieldsDownTheStrakeIsGutted() {
        Rig rig = new Rig();
        rig.lowerShields();
        NullstarLedger.Snapshot books = rig.fire(1L);
        int destroyed = rig.destroyed();
        System.out.println("NULLSTAR strake shields down: built=" + rig.built.size() + " destroyed=" + destroyed
                + " ledger=" + books.buckets());
        assertTrue(destroyed >= rig.built.size() / 10, "destroyed " + destroyed + " of " + rig.built.size());
        assertEquals(0, books.get(Bucket.SHIELD));
        assertEquals(0, books.get(Bucket.DISSIPATED_REFUSED));
    }

    @Test
    @DisplayName("polarized, shields down: her sections absorb first and the plating takes less")
    void polarizationAbsorbsBeforeThePlating() {
        Rig bare = new Rig();
        bare.lowerShields();
        NullstarLedger.Snapshot bareBooks = bare.fire(2L);

        Rig rig = new Rig();
        rig.polarize();
        rig.lowerShields();
        NullstarLedger.Snapshot books = rig.fire(3L);
        System.out.println("NULLSTAR strake polarized: destroyed=" + rig.destroyed() + " (bare " + bare.destroyed()
                + ") ledger=" + books.buckets());
        assertTrue(books.get(Bucket.FIELD) > bareBooks.get(Bucket.FIELD),
                "the polarized sections took more than her breach fields alone: " + books.get(Bucket.FIELD)
                        + " against " + bareBooks.get(Bucket.FIELD));
        assertTrue(rig.destroyed() <= bare.destroyed(), "polarization never makes a hit worse");
    }

    @Test
    @DisplayName("shields up and charged: her struck face absorbs its charge first")
    void shieldsUpTheFaceAbsorbsFirst() {
        Rig bare = new Rig();
        bare.lowerShields();
        bare.fire(4L);

        Rig rig = new Rig();
        rig.run(4_000, () -> rig.harness.shields.snapshot(rig.ship).orElseThrow().region(ShieldRegion.STARBOARD)
                .charge() >= rig.harness.shields.snapshot(rig.ship).orElseThrow().region(ShieldRegion.STARBOARD)
                .capacity() - 1);
        double before = rig.harness.shields.snapshot(rig.ship).orElseThrow().region(ShieldRegion.STARBOARD).charge();
        NullstarLedger.Snapshot books = rig.fire(5L);
        System.out.println("NULLSTAR strake shields up: starboard charge=" + before + " destroyed=" + rig.destroyed()
                + " (bare " + bare.destroyed() + ") ledger=" + books.buckets());
        double capacity = rig.harness.shields.snapshot(rig.ship).orElseThrow().region(ShieldRegion.STARBOARD)
                .capacity();
        assertTrue(before > 0 && before >= capacity - 1, "her starboard face charged: " + before + "/" + capacity);
        assertTrue(books.get(Bucket.SHIELD) >= (long) before, "the face's whole charge: " + books.get(Bucket.SHIELD));
        assertTrue(rig.destroyed() <= bare.destroyed(), "a shield never makes a hit worse");
    }
}
