package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.ContactDamageIntegrationTest.Rig;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.Test;

class SupportLossTest {
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockCell CUT = new BlockCell(0, 0, 0);

    @Test
    void emergencyFieldCannotCarryTheLoadOfASeveredPylon() {
        var field = new BlockTypeId("voidcraft", "breach_field");
        for (boolean before : List.of(false, true)) {
            var rig = fixture();
            var pod = rig.registry.recordsOf(rig.ship).get(1);
            if (before) {
                for (int x = -1; x <= 1; x++) {
                    rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(
                            CUT.offset(x, 1, 0), x == 0 ? field : PLATE));
                }
            }
            rig.commit(rig.admit(rig.plan(1, 4_000_000), 100));
            ticks(rig, 40);
            if (!before) {
                rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(CUT, field));
                ticks(rig, 40);
            }
            assertEquals(ComponentOperatingState.DISCONNECTED, rig.registry.get(pod.key())
                    .orElseThrow().operatingState(), "field in place before impact = " + before);
            assertEquals(before ? 4 : 3, rig.state.support(rig.ship).orElseThrow().regions().get(0).count());
            rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(CUT, PLATE));
            ticks(rig, 40);
            assertTrue(rig.state.support(rig.ship).isEmpty());
            assertEquals(ComponentOperatingState.OPERATIONAL, rig.registry.get(pod.key())
                    .orElseThrow().operatingState());
        }
    }

    @Test
    void exactReplacementCallbacksSurviveCoalescedStructureEvents() {
        var rig = fixture();
        rig.commit(rig.admit(rig.plan(1, 4_000_000), 100));
        ticks(rig, 40);
        rig.state.replaced(rig.ship, CUT.offset(1, 0, 0));
        rig.state.replaced(rig.ship, CUT.offset(2, 0, 0));
        var seeds = rig.state.support(rig.ship).orElseThrow().seeds();
        assertTrue(seeds.contains(CUT.offset(1, 0, 0)) && seeds.contains(CUT.offset(2, 0, 0)));
    }

    @Test
    void aRecheckNeverRestoresThePodWhenItsOutermostCellsAloneWereRemoved() {
        var rig = fixture();
        rig.commit(rig.admit(rig.plan(1, 4_000_000), 100));
        ticks(rig, 40);
        for (int x = 1; x <= 2; x++) {
            rig.world.authorBlockChange(rig.ship, new BlockMutation.RemoveBlock(CUT.offset(x, 0, 0)));
        }
        ticks(rig, 40);
        assertEquals(1, rig.state.support(rig.ship).orElseThrow().regions().get(0).count());
    }

    @Test
    void aLongPylonWalkNeverExceedsTheServerVisitLimitAndSleepsWhenSettled() {
        var rig = fixture();
        for (int x = -1_000; x < -5; x++) {
            rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(CUT.offset(x, 0, 0), PLATE));
        }
        for (int x = 4; x <= 300; x++) {
            rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(CUT.offset(x, 0, 0), PLATE));
        }
        rig.commit(rig.admit(rig.plan(1, 4_000_000), 100));
        int visits = 0;
        for (int tick = 0; tick < 600; tick++) {
            ticks(rig, 1);
            int spent = rig.state.supportVisits(rig.ship);
            assertTrue(spent <= 8);
            visits += spent;
        }
        assertTrue(visits > 300 && visits < 4_800);
        assertEquals(0, rig.state.supportVisits(rig.ship));
        assertEquals(300, rig.state.support(rig.ship).orElseThrow().regions().get(0).count());
    }

    @Test
    void localRepairOfPreviouslyInoperativeEquipmentCannotBypassMissingSupport() {
        var rig = fixture();
        var machine = rig.registry.recordsOf(rig.ship).get(1);
        var offline = rig.registry.update(machine.key(), rig.ship, machine.revision(), machine.health(),
                ComponentOperatingState.INOPERATIVE, machine.extension(),
                dev.voidcraft.model.component.ComponentCause.DAMAGE, rig.world.tick()).orElseThrow();
        rig.commit(rig.admit(rig.plan(1, 4_000_000), 100));
        ticks(rig, 40);
        rig.registry.update(machine.key(), rig.ship, offline.revision(), machine.health(),
                ComponentOperatingState.OPERATIONAL, machine.extension(),
                dev.voidcraft.model.component.ComponentCause.REPAIR, rig.world.tick()).orElseThrow();
        ticks(rig, 40);
        assertEquals(ComponentOperatingState.DISCONNECTED, rig.registry.get(machine.key()).orElseThrow()
                .operatingState());
    }

    private Rig fixture() {
        var rig = new Rig(1, PLATE, new DamageConfig(DamageTier.S, 16, 8, 8, 1024, 1024));
        for (int x = -5; x <= 3; x++) {
            if (x != 0) {
                rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(CUT.offset(x, 0, 0), PLATE));
            }
        }
        rig.registry.restoreShip(rig.ship, List.of(rig.component(1, CUT.offset(-1, 0, 0), 1),
                rig.component(2, CUT.offset(2, 0, 0), 1))).orElseThrow();
        return rig;
    }

    private void ticks(Rig rig, int count) {
        for (int step = 0; step < count; step++) {
            rig.world.advanceTick();
            rig.engine.beginTick(rig.world.tick());
            rig.engine.commitResolved();
        }
    }

    @Test
    void committedPylonCutDisablesOnlyTheUnsupportedMachineAndRepairRestoresIt() {
        var rig = fixture();
        var before = rig.registry.recordsOf(rig.ship);
        rig.commit(rig.admit(rig.plan(1, 4_000_000), 100));
        assertFalse(rig.world.placedBlocks(rig.ship).containsKey(CUT));
        ticks(rig, 1);
        assertEquals(before, rig.registry.recordsOf(rig.ship), "a partial walk cannot disable equipment");
        var cut = rig.state.support(rig.ship).orElseThrow();
        assertEquals(dev.voidcraft.model.damage.PartitionVerdict.INCONCLUSIVE, cut.verdict());
        rig.world.markRegionNotResident(rig.ship, true);
        ticks(rig, 10);
        assertEquals(before, rig.registry.recordsOf(rig.ship));
        rig.world.markRegionNotResident(rig.ship, false);
        ticks(rig, 40);
        var result = rig.state.support(rig.ship).orElseThrow();
        assertEquals(dev.voidcraft.model.damage.PartitionVerdict.DISCONNECTED, result.verdict());
        assertEquals(1, result.regions().size());
        assertEquals(3, result.regions().get(0).count());
        assertEquals(CUT.offset(1, 0, 0), result.regions().get(0).box().min());
        assertEquals(CUT.offset(3, 0, 0), result.regions().get(0).box().max());
        var after = rig.registry.recordsOf(rig.ship);
        assertEquals(before.get(0), after.get(0));
        assertEquals(before.get(1).health(), after.get(1).health());
        assertTrue(ComponentConditionLedger.lost(after.get(1).operatingState()), "nacelle has no support");
        assertEquals(8, rig.world.placedBlocks(rig.ship).size());
        assertEquals(1, rig.world.directory().activeShips().size());
        rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(CUT, PLATE));
        ticks(rig, 40);
        assertTrue(rig.state.support(rig.ship).isEmpty());
        assertEquals(ComponentOperatingState.OPERATIONAL, rig.registry.get(after.get(1).key())
                .orElseThrow().operatingState());
    }

    @Test
    void aRemainingBraceOrRefusalDoesNotDisableAnything() {
        for (boolean brace : List.of(false, true)) {
            var rig = fixture();
            var before = rig.registry.recordsOf(rig.ship);
            if (brace) {
                for (int x = -1; x <= 1; x++) {
                    rig.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(CUT.offset(x, 1, 0), PLATE));
                }
            }
            var plan = rig.admit(rig.plan(1, 4_000_000), 100);
            if (brace) {
                rig.commit(plan);
            } else {
                rig.world.markRegionNotResident(rig.ship, true);
                assertFalse(rig.engine.commitContact(DamageOrigin.SERVER, plan).isAvailable());
                rig.world.markRegionNotResident(rig.ship, false);
            }
            ticks(rig, 40);
            assertTrue(rig.state.support(rig.ship).isEmpty());
            assertEquals(before, rig.registry.recordsOf(rig.ship));
        }
    }
}
