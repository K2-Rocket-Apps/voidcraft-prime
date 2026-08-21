package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Golden pipeline cases. Every number below is hand-computed from the fixture's material table;
 * none of them is a bound, because a bound passes for answers that are wrong in the direction the
 * bound leaves open.
 */
class DamagePipelineGoldenTest {

    private static final WorldPoint CENTRE = new WorldPoint(0.5, 0.5, 0.5);
    private static final WorldVector PLUS_X = new WorldVector(1, 0, 0);

    @Nested
    @DisplayName("golden pipeline")
    class Pipeline {

        @Test
        @DisplayName("a fully absorbed hit commits no mutations and does not sample the hull")
        void shieldAbsorbsAll() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
            int samples = fx.hull().sampleCount();
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    new dev.voidcraft.model.damage.DamageHit(
                            fx.handle(), 1L, CENTRE, java.util.Optional.empty(),
                            12, 12, 0, DamageKind.RAY, 0, "absorbed", 1L)).orElseThrow();
            assertEquals(12, plan.energy().shieldAbsorbed());
            assertEquals(0, plan.energy().residual());
            assertEquals(0, plan.energy().bypassed());
            assertEquals(List.of(), plan.mutations());
            assertEquals(0, plan.mutationUnits());
            // The shield stage answered before the hull was ever consulted.
            assertEquals(samples, fx.hull().sampleCount());
            fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertTrue(fx.hull().sample(new BlockCell(0, 0, 0)).orElseThrow().solid());
        }

        @Test
        @DisplayName("full bypass skips the shield and destroys a thin plate")
        void fullBypassDestroysThin() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    new dev.voidcraft.model.damage.DamageHit(
                            fx.handle(), 1L, CENTRE, java.util.Optional.empty(),
                            3, 100, 1000, DamageKind.RAY, 0, "bypass", 1L)).orElseThrow();
            assertEquals(0, plan.energy().shieldAbsorbed());
            assertEquals(3, plan.energy().bypassed());
            assertEquals(3, plan.energy().residual());
            assertEquals(1, plan.energy().toughnessSpent());
            assertEquals(2, plan.energy().leftoverExit());
            assertEquals(
                    List.of(new BlockMutation.RemoveBlock(new BlockCell(0, 0, 0))), plan.mutations());
            fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertFalse(fx.hull().sample(new BlockCell(0, 0, 0)).orElseThrow().solid());
        }

        @Test
        @DisplayName("thick armor bounces a weak hit with no block mutation and no dirty cell")
        void thickArmorBounce() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THICK);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, PLUS_X, 5)).orElseThrow();
            assertEquals(List.of(), plan.mutations());
            assertEquals(5, plan.energy().armorSpent());
            assertEquals(0, plan.energy().toughnessSpent());
            assertEquals(0, plan.energy().leftoverExit());
            // Nothing changed at the cell, so nothing downstream may be told to rebuild it.
            assertEquals(List.of(), plan.dirtyCells());
            assertTrue(plan.dirtyRegion().isEmpty());
            assertEquals(0, plan.mutationUnits());
        }

        @Test
        @DisplayName("layered thick then inner foam: leftover after the plate continues")
        void layeredPenetration() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THICK);
            fx.hull().put(new BlockCell(1, 0, 0), DamageFixture.INNER);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, PLUS_X, 50)).orElseThrow();
            // 10 armor on the plate, 8*4 to break it, 2*1 to break the foam, 6 exits the far side.
            assertEquals(2, plan.mutations().size());
            assertEquals(10, plan.energy().armorSpent());
            assertEquals(34, plan.energy().toughnessSpent());
            assertEquals(6, plan.energy().leftoverExit());
            assertEquals(0, plan.energy().stopped());
            assertEquals(List.of(new BlockCell(0, 0, 0), new BlockCell(1, 0, 0)), plan.dirtyCells());
            fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertFalse(fx.hull().sample(new BlockCell(0, 0, 0)).orElseThrow().solid());
            assertFalse(fx.hull().sample(new BlockCell(1, 0, 0)).orElseThrow().solid());
        }

        @Test
        @DisplayName("a destroyed cell maps the occupying component to zero health")
        void componentFanOut() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            BlockCell cell = new BlockCell(0, 0, 0);
            fx.hull().put(cell, DamageFixture.THIN);
            fx.hull().placeOccupant(
                    new DamageOccupant(new ComponentKey(7L), cell, new ComponentHealth(4, 4)));
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, 2)).orElseThrow();
            assertEquals(1, plan.componentStrikes().size());
            assertEquals(0, plan.componentStrikes().get(0).healthAfter().current());
            assertEquals(4, plan.componentStrikes().get(0).healthBefore().current());
            assertEquals(cell, plan.componentStrikes().get(0).cell());
            assertEquals(7L, plan.componentStrikes().get(0).key().value());
            assertEquals(2, plan.mutationUnits());
            fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertEquals(0, fx.hull().occupantsAt(cell).get(0).health().current());
        }

        @Test
        @DisplayName("a partial integrity hit reduces the occupant without destroying the block")
        void partialComponentDamage() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            BlockCell cell = new BlockCell(0, 0, 0);
            fx.hull().put(cell, DamageFixture.THICK);
            fx.hull().placeOccupant(
                    new DamageOccupant(new ComponentKey(3L), cell, new ComponentHealth(9, 9)));
            // 26 energy: 10 armor, 16 work, 16/4 = 4 integrity of 8 removed, the block survives.
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, PLUS_X, 26)).orElseThrow();
            assertEquals(List.of(), plan.mutations());
            assertEquals(1, plan.componentStrikes().size());
            assertEquals(5, plan.componentStrikes().get(0).healthAfter().current());
            assertEquals(List.of(cell), plan.dirtyCells());
            assertEquals(10, plan.energy().armorSpent());
            assertEquals(16, plan.energy().toughnessSpent());
            assertEquals(0, plan.energy().leftoverExit());
        }

        @Test
        @DisplayName("a blast occupies the Euclidean ball in distance order and conserves energy")
        void blastBall() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            for (int x = -1; x <= 1; x++) {
                for (int y = -1; y <= 1; y++) {
                    for (int z = -1; z <= 1; z++) {
                        fx.hull().put(new BlockCell(x, y, z), DamageFixture.THIN);
                    }
                }
            }
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.blast(fx.handle(), 1L, CENTRE, 20, 1)).orElseThrow();
            assertEquals(DamageKind.BLAST, plan.kind());
            // The radius-1 ball is exactly the centre and its six face neighbours.
            assertEquals(7, plan.mutations().size());
            assertEquals(0, plan.energy().armorSpent());
            assertEquals(7, plan.energy().toughnessSpent());
            assertEquals(13, plan.energy().leftoverExit());
            assertEquals(List.of(
                    new BlockCell(0, 0, 0),
                    new BlockCell(-1, 0, 0),
                    new BlockCell(0, -1, 0),
                    new BlockCell(0, 0, -1),
                    new BlockCell(0, 0, 1),
                    new BlockCell(0, 1, 0),
                    new BlockCell(1, 0, 0)), plan.dirtyCells());
            // The surrounding shell is untouched, so the hull is still one piece.
            assertEquals(PartitionVerdict.CONNECTED, plan.partition());
        }

        @Test
        @DisplayName("a destroyed volatile cell proposes one follow-up blast and never recurses")
        void secondaryProposal() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.ORDNANCE);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).orElseThrow();
            assertEquals(1, plan.secondaryProposals().size());
            assertEquals(new BlockCell(0, 0, 0), plan.secondaryProposals().get(0).cell());
            assertEquals(2, plan.secondaryProposals().get(0).blast().radiusCells());
            assertEquals(12, plan.secondaryProposals().get(0).blast().energy());
            assertEquals("golden-1", plan.secondaryProposals().get(0).causeRef());

            // The follow-up the server turns that into proposes nothing further, even though it
            // destroys more ordnance. One committed plan causes at most one further plan.
            DamageFixture.Fixture second = DamageFixture.tierS();
            second.hull().put(new BlockCell(0, 0, 0), DamageFixture.ORDNANCE);
            second.hull().put(new BlockCell(1, 0, 0), DamageFixture.ORDNANCE);
            DamagePlan derived = second.commands().resolve(
                    DamageOrigin.SERVER,
                    new dev.voidcraft.model.damage.DamageHit(
                            second.handle(), 1L, CENTRE, java.util.Optional.empty(),
                            12, 0, 0, DamageKind.SECONDARY_BLAST, 2, "secondary", 1L)).orElseThrow();
            assertEquals(2, derived.mutations().size());
            assertEquals(List.of(), derived.secondaryProposals());
        }
    }

    @Nested
    @DisplayName("representative geometries")
    class Geometry {

        @Test
        @DisplayName("a one-cell thin wall is destroyed by a unit of energy")
        void thinWall() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, PLUS_X, 1)).orElseThrow();
            assertEquals(1, plan.mutations().size());
            assertEquals(0, plan.energy().leftoverExit());
        }

        @Test
        @DisplayName("a four-cell thick slab stops a 40-energy ray inside the first plate")
        void thickSlab() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            for (int x = 0; x < 4; x++) {
                fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THICK);
            }
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, PLUS_X, 40)).orElseThrow();
            // 10 armor, 30 work, 30/4 = 7 integrity; 2 sub-integrity energy stops in the plate.
            assertEquals(List.of(), plan.mutations());
            assertEquals(10, plan.energy().armorSpent());
            assertEquals(28, plan.energy().toughnessSpent());
            assertEquals(2, plan.energy().stopped());
            assertEquals(0, plan.energy().leftoverExit());
        }

        @Test
        @DisplayName("a sloped +X+Y walk hits the documented X-then-Y cells")
        void sloped() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(1, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(1, 1, 0), DamageFixture.THIN);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 1, 0), 3))
                    .orElseThrow();
            assertEquals(List.of(
                    new BlockCell(0, 0, 0),
                    new BlockCell(1, 0, 0),
                    new BlockCell(1, 1, 0)), plan.dirtyCells());
            assertEquals(3, plan.mutations().size());
            assertEquals(0, plan.energy().leftoverExit());
        }

        @Test
        @DisplayName("a corner +X+Y+Z walk hits X then Y then Z")
        void corner() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(1, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(1, 1, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(1, 1, 1), DamageFixture.THIN);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 1, 1), 4))
                    .orElseThrow();
            assertEquals(List.of(
                    new BlockCell(0, 0, 0),
                    new BlockCell(1, 0, 0),
                    new BlockCell(1, 1, 0),
                    new BlockCell(1, 1, 1)), plan.dirtyCells());
            assertEquals(4, plan.mutations().size());
        }

        @Test
        @DisplayName("an edge hit that grazes a corner spends nothing on the cells it misses")
        void edgeGraze() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            // Only the cell diagonally off the walk is solid; the +X+Y walk never enters it.
            fx.hull().put(new BlockCell(0, 1, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(1, 0, 0), DamageFixture.THIN);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 1, 0), 1))
                    .orElseThrow();
            assertEquals(List.of(new BlockCell(1, 0, 0)), plan.dirtyCells());
            assertTrue(fx.hull().sample(new BlockCell(0, 1, 0)).orElseThrow().solid());
        }

        @Test
        @DisplayName("a negative-direction ray walks away from the impact, not towards the origin")
        void negativeDirection() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            for (int x = -3; x <= 3; x++) {
                fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
            }
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(-1, 0, 0), 3))
                    .orElseThrow();
            assertEquals(List.of(
                    new BlockCell(0, 0, 0),
                    new BlockCell(-1, 0, 0),
                    new BlockCell(-2, 0, 0)), plan.dirtyCells());
        }
    }

    @Nested
    @DisplayName("split observation")
    class Split {

        @Test
        @DisplayName("cutting a three-block bar reports DISCONNECTED and mints no ship key")
        void barSplit() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(1, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(2, 0, 0), DamageFixture.THIN);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, new WorldPoint(1.5, 0.5, 0.5), 2))
                    .orElseThrow();
            assertEquals(PartitionVerdict.DISCONNECTED, plan.partition());
            assertTrue(dev.voidcraft.model.damage.DamageOwnershipPolicy.successorToMigrate(
                    plan.split(), java.util.Optional.empty()).isEmpty());
        }

        @Test
        @DisplayName("a 600-block bar cut is INCONCLUSIVE inside the visit budget")
        void inconclusiveBar() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            for (int x = 0; x < 600; x++) {
                fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
            }
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, new WorldPoint(300.5, 0.5, 0.5), 2))
                    .orElseThrow();
            assertEquals(PartitionVerdict.INCONCLUSIVE, plan.partition());
            assertEquals(fx.pipeline().config().partitionVisitBudget(), plan.split().visitBudget());
            assertTrue(plan.split().cellsVisited() <= plan.split().visitBudget());
        }

        @Test
        @DisplayName("a destroyed cell that leaves a solid remnant does not sever the hull")
        void solidRemnantIsNotACut() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(1, 0, 0), DamageFixture.SLAGGING);
            fx.hull().put(new BlockCell(2, 0, 0), DamageFixture.THIN);
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, new WorldPoint(1.5, 0.5, 0.5), 1))
                    .orElseThrow();
            assertEquals(
                    List.of(new BlockMutation.SetBlock(new BlockCell(1, 0, 0), DamageFixture.SLAG)),
                    plan.mutations());
            // The cell is still solid after the mutation, so it still conducts.
            assertEquals(PartitionVerdict.CONNECTED, plan.partition());
            fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
            assertTrue(fx.hull().sample(new BlockCell(1, 0, 0)).orElseThrow().solid());
        }

        @Test
        @DisplayName("two fragments rejoined by a later hit's remnant observe CONNECTED again")
        void mergeObservation() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            // A bar with a gap: the two halves are separate pieces of the same ship.
            for (int x = 0; x < 3; x++) {
                fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
            }
            for (int x = 4; x < 7; x++) {
                fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
            }
            fx.hull().put(new BlockCell(3, 0, 0), DamageFixture.SLAGGING);
            // Destroying the bridging cell into slag keeps both halves joined; observing the cut
            // around it must not report a split, and must not propose a migration.
            DamagePlan plan = fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), 1L, new WorldPoint(3.5, 0.5, 0.5), 1))
                    .orElseThrow();
            assertEquals(PartitionVerdict.CONNECTED, plan.partition());
            assertTrue(dev.voidcraft.model.damage.DamageOwnershipPolicy.successorToMigrate(
                    plan.split(), java.util.Optional.of(new dev.voidcraft.model.ship.ShipKey(2L)))
                    .isEmpty());
        }

        @Test
        @DisplayName("the verdict does not depend on the order the cut cells are supplied in")
        void verdictIsIndependentOfCutOrder() {
            // Asymmetric on purpose: one severed fragment of two cells, one of 400. A walk seeded
            // from a single arbitrary seed answers DISCONNECTED when it happens to start in the
            // small fragment and INCONCLUSIVE when it starts in the large one, for identical
            // geometry — and which it picks came from a JVM-salted set iteration order that is
            // fixed within a run, so no in-process loop could ever catch it. Permuting the cut is
            // what makes the dependence observable, and the multi-source walk removes it.
            DamageFixture.Fixture fx = DamageFixture.tierS();
            fx.hull().put(new BlockCell(-2, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(-1, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
            fx.hull().put(new BlockCell(0, 1, 0), DamageFixture.THIN);
            for (int x = 1; x <= 400; x++) {
                fx.hull().put(new BlockCell(x, 1, 0), DamageFixture.THIN);
            }
            List<BlockCell> cut = List.of(new BlockCell(0, 0, 0), new BlockCell(0, 1, 0));
            CellOccupancy view = fx.pipeline().occupancyView();
            PartitionVerdict forward = StructuralPartition
                    .observe(view, cut, 256).orElseThrow().verdict();
            PartitionVerdict reversed = StructuralPartition
                    .observe(view, List.of(cut.get(1), cut.get(0)), 256).orElseThrow().verdict();
            assertEquals(forward, reversed, "the verdict changed with the order of the cut");
            // And it is the conclusive answer, not the safe deferral: the two-cell fragment is
            // fully explorable inside the budget however large the other side is.
            assertEquals(PartitionVerdict.DISCONNECTED, forward);
        }

        @Test
        @DisplayName("a bounded observation never reports visiting more cells than its budget")
        void visitsNeverExceedTheBudget() {
            DamageFixture.Fixture fx = DamageFixture.tierS();
            for (int x = -4; x <= 4; x++) {
                for (int y = -4; y <= 4; y++) {
                    for (int z = -4; z <= 4; z++) {
                        fx.hull().put(new BlockCell(x, y, z), DamageFixture.THIN);
                    }
                }
            }
            List<BlockCell> cut = new java.util.ArrayList<>();
            for (int y = -4; y <= 4; y++) {
                for (int z = -4; z <= 4; z++) {
                    cut.add(new BlockCell(0, y, z));
                }
            }
            CellOccupancy view = fx.pipeline().occupancyView();
            // The seed sweep alone would sample 6 * 81 neighbours. A tight budget must bound that
            // sweep too, not just the walk that follows it.
            for (int budget : new int[] {1, 8, 64, 256}) {
                SplitObservation observed =
                        StructuralPartition.observe(view, cut, budget).orElseThrow();
                assertTrue(observed.cellsVisited() <= budget,
                        "budget " + budget + " visited " + observed.cellsVisited());
            }
        }
    }
}
