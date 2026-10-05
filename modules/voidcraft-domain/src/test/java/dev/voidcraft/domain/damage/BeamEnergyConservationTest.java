package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A standard beam shot through the authoritative P7/P8 plan against the USS Cosco's production hull materials:
 * one shot spends one energy budget, cell by cell, and stops in the first cell it cannot defeat. The energy is
 * the merged turret's own tuning, never a literal, so a rebalance moves these numbers rather than breaking them.
 */
class BeamEnergyConservationTest {

    private static final int BEAM = WeaponTuning.beamDefaults().shotEnergyCost();
    private static final BlockTypeId CAPITAL_ARMOR = new BlockTypeId("voidcraft", "capital_armor");
    private static final BlockTypeId CAPITAL_HULL_PLATE = new BlockTypeId("voidcraft", "capital_hull_plate");
    private static final BlockTypeId SPALL_LINER = new BlockTypeId("voidcraft", "spall_liner");
    private static final BlockTypeId CATWALK = new BlockTypeId("voidcraft", "catwalk");
    private static final BlockCell FIRST = new BlockCell(0, 0, 0);
    private static final BlockCell SECOND = new BlockCell(1, 0, 0);
    private static final ModelVector PLUS_X = new ModelVector(1, 0, 0);

    @Test
    @DisplayName("A: a 250 beam leaves a capital armour cell standing, 7 of its 96 integrity gone")
    void oneShotIntoCapitalArmour() {
        Fixture fx = fixture(identity());
        fx.hull.put(FIRST, CAPITAL_ARMOR);
        DamagePlan plan = fx.fire(1L, FIRST, PLUS_X);
        assertEquals(250, BEAM, "the energy these numbers are for");
        assertEquals(List.of(), plan.mutations(), "nothing destroyed");
        assertEquals(List.of(new BlockIntegrityChange(FIRST, CAPITAL_ARMOR, 96, 96, 89)), plan.integrityChanges());
        assertEquals(new EnergyAccount(BEAM, 0, 0, BEAM, 64, 168, 0, 18), plan.energy());
    }

    @Test
    @DisplayName("B: fourteen 250 shots at the same capital armour cell defeat it, and not one fewer")
    void sustainedFireAtOneCell() {
        Fixture fx = fixture(identity());
        fx.hull.put(FIRST, CAPITAL_ARMOR);
        int shots = 0;
        while (fx.hull.sample(FIRST).orElseThrow().type().equals(CAPITAL_ARMOR)) {
            shots++;
            fx.commit(fx.fire(shots, FIRST, PLUS_X), shots);
            assertTrue(shots < 100, "never defeated");
        }
        assertEquals(14, shots);
        assertEquals(new BlockTypeId("voidcraft", "slag"), fx.hull.sample(FIRST).orElseThrow().type(),
                "a defeated capital plate leaves slag, which a later shot must still clear");
    }

    @Test
    @DisplayName("C: the second of two capital armour cells in line is untouched while the first stands, "
            + "and by what is left when the first falls")
    void twoArmourCellsInLine() {
        Fixture fx = fixture(identity());
        fx.hull.put(FIRST, CAPITAL_ARMOR);
        fx.hull.put(SECOND, CAPITAL_ARMOR);
        for (long shot = 1; shot <= 14; shot++) {
            DamagePlan plan = fx.fire(shot, FIRST, PLUS_X);
            for (BlockIntegrityChange change : plan.integrityChanges()) {
                assertEquals(FIRST, change.cell(), "shot " + shot + " touched " + change.cell());
            }
            assertFalse(plan.dirtyCells().contains(SECOND), "shot " + shot);
            fx.commit(plan, shot);
        }
        // The fourteenth shot defeated the first cell with 66 left, which pays the second cell's armour class
        // of 64 and has two, less than one integrity point's 24, to spend.
        assertEquals(CAPITAL_ARMOR, fx.hull.sample(SECOND).orElseThrow().type());
        assertEquals(96, fx.pipeline.damageState().remainingIntegrity(fx.handle.ship(), SECOND, CAPITAL_ARMOR, 96));
    }

    @Test
    @DisplayName("D: a shot that defeats a hull plate carries only its remainder on, which bounces off armour "
            + "and scratches a second plate")
    void residualAfterADefeatedCell() {
        Fixture armoured = fixture(identity());
        armoured.hull.put(FIRST, CAPITAL_HULL_PLATE);
        armoured.hull.put(SECOND, CAPITAL_ARMOR);
        DamagePlan stopped = armoured.fire(1L, FIRST, PLUS_X);
        assertEquals(List.of(new BlockMutation.RemoveBlock(FIRST)), stopped.mutations());
        assertEquals(1, stopped.integrityChanges().size(), "the armour behind the plate is untouched");
        // 212 pays for the plate; the 38 left is within the armour's class of 64, so it is all armour spend.
        assertEquals(new EnergyAccount(BEAM, 0, 0, BEAM, 20 + 38, 192, 0, 0), stopped.energy());

        Fixture plated = fixture(identity());
        plated.hull.put(FIRST, CAPITAL_HULL_PLATE);
        plated.hull.put(SECOND, CAPITAL_HULL_PLATE);
        DamagePlan scratched = plated.fire(1L, FIRST, PLUS_X);
        assertEquals(List.of(new BlockMutation.RemoveBlock(FIRST)), scratched.mutations());
        assertEquals(new BlockIntegrityChange(SECOND, CAPITAL_HULL_PLATE, 24, 24, 22),
                scratched.integrityChanges().get(1), "38 left: 20 to its armour class, 16 for two integrity");
        assertEquals(new EnergyAccount(BEAM, 0, 0, BEAM, 40, 192 + 16, 0, 2), scratched.energy());
    }

    @Test
    @DisplayName("E: one shot charges each cell on its path once, even on an oblique line through a solid block")
    void noCellChargedTwice() {
        Fixture fx = fixture(identity());
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 6; y++) {
                for (int z = 0; z < 6; z++) {
                    fx.hull.put(new BlockCell(x, y, z), CATWALK);
                }
            }
        }
        DamagePlan plan = fx.fire(1L, FIRST, new ModelVector(1, 0.73, 0.41));
        assertTrue(plan.mutations().size() > 3, "an oblique shot through trim cuts several cells");
        Set<BlockCell> charged = new HashSet<>();
        for (BlockIntegrityChange change : plan.integrityChanges()) {
            assertTrue(charged.add(change.cell()), "charged twice: " + change.cell());
        }
        Set<BlockCell> removed = new HashSet<>();
        for (BlockMutation mutation : plan.mutations()) {
            assertTrue(removed.add(mutation.cell()), "removed twice: " + mutation.cell());
        }
        EnergyAccount energy = plan.energy();
        assertEquals(BEAM, energy.armorSpent() + energy.toughnessSpent() + energy.leftoverExit() + energy.stopped());
    }

    @Test
    @DisplayName("F: a Valkyrien Skies ship's rotated shipyard frame resolves the same plan as an identity frame")
    void shipyardFrameMatchesIdentity() {
        // A shipyard-scale model anchor, a world anchor off the grid and a turn about a skewed axis by no multiple
        // of 90 degrees: the round trip the hit's world impact and heading take through the ship's frame.
        Rotation yawPitch = Rotation.ofAxisAngle(0.3, 1, -0.2, Math.toRadians(37));
        ShipFrame shipyard = new ShipFrame(new DimensionKey("minecraft", "overworld"),
                new ModelPoint(2.0e7, 64, 2.0e7), new WorldPoint(103.27, 71.5, -40.7), yawPitch, 1.0);
        BlockCell first = new BlockCell(20_000_003, 64, 20_000_005);
        BlockCell second = new BlockCell(20_000_004, 64, 20_000_005);
        Fixture fx = fixture(shipyard);
        fx.hull.put(first, CAPITAL_HULL_PLATE);
        fx.hull.put(second, CAPITAL_ARMOR);
        DamagePlan plan = fx.fire(1L, first, PLUS_X);
        assertEquals(List.of(new BlockMutation.RemoveBlock(first)), plan.mutations());
        assertEquals(List.of(first), plan.integrityChanges().stream().map(BlockIntegrityChange::cell).toList());
        assertEquals(new EnergyAccount(BEAM, 0, 0, BEAM, 20 + 38, 192, 0, 0), plan.energy());
    }

    private static ShipFrame identity() {
        return DamageFixture.identityFrame();
    }

    private static Fixture fixture(ShipFrame frame) {
        ShipHandle handle = new ShipHandle(new ShipKey(279L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        DamageConfig config = DamageConfig.defaults(DamageTier.S);
        DamagePipeline pipeline = new DamagePipeline(hull, ProductionMaterialCatalog.create(),
                config, ProtectionPolicy.ALLOW_ALL, new DamageWorkBudget(config), Optional.empty());
        pipeline.bindFrame(handle, 1L, frame);
        pipeline.beginTick(new TickStamp(1L));
        return new Fixture(handle, hull, pipeline, new DamageCommands(pipeline), frame);
    }

    private record Fixture(ShipHandle handle, DamageHull hull, DamagePipeline pipeline,
            DamageCommands commands, ShipFrame frame) {

        /** One beam shot: the struck cell's centre and the shooter's heading, both carried into world space. */
        DamagePlan fire(long sequence, BlockCell struck, ModelVector heading) {
            pipeline.beginTick(new TickStamp(sequence));
            WorldPoint impact = frame.toWorld(struck.centreInModel());
            WorldVector incoming = frame.toWorld(heading);
            return commands.resolve(DamageOrigin.SERVER, new DamageHit(handle, 1L, impact, Optional.of(incoming),
                    BEAM, 0, 0, DamageKind.RAY, 0, WeaponTuning.beamDefaults().maxRangeCells(),
                    "beam-" + sequence, sequence)).orElseThrow();
        }

        void commit(DamagePlan plan, long tick) {
            commands.commit(DamageOrigin.SERVER, plan, new TickStamp(tick)).orElseThrow();
        }
    }
}
