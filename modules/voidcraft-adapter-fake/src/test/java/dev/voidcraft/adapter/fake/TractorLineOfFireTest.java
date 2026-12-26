package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorLineOfFire;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorFaultCode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a tractor beam's line meets, walked against real fake hulls (ADR-0072 D8, issue #275): the
 * firing ship's own hull, another ship, the target's holding face, a third party's, and nothing — for
 * an engage and for a held link's re-check — plus the two rules that keep a crew's own shields and a
 * bystander out of it.
 *
 * <p>The geometry is {@link TractorWorld}'s: the source's emitter one cell above its +X edge at world
 * (4.5, 101.5, 2.5) pointing +X, and the target's -X face at world x = 30.
 */
class TractorLineOfFireTest {

    private static final ModelPoint EMITTER = TractorWorld.EMITTER_CELL.centreInModel();
    private static final double RANGE = 96.0;
    private static final WorldPoint TARGET_CELL = new WorldPoint(30.5, 101.5, 2.5);

    private final Map<ShipKey, ShieldFieldLookup.Field> fields = new HashMap<>();
    private final TractorWorld rig = new TractorWorld(ship -> Optional.ofNullable(fields.get(ship)));
    private final TractorLineOfFire line = new TractorLineOfFire(
            rig.world.blocks(), rig.world.locator(), rig.world.state(), ship -> Optional.ofNullable(fields.get(ship)));

    @Test
    @DisplayName("boresight latches the first foreign hull's first cell on the line")
    void boresightLatchesTheFirstForeignCell() {
        TractorLineOfFire.Outcome outcome = engage(Optional.empty());

        TractorLineOfFire.Latch latch = outcome.latch().orElseThrow(() -> new AssertionError(outcome.toString()));
        assertEquals(rig.target, latch.target().ship());
        assertEquals(new BlockCell(0, 1, 2), latch.cell(), "the target's -X face, at the beam's height");
        assertEquals(25.5, latch.distance(), 1e-6, "from the emitter centre to where the line entered the cell");
    }

    @Test
    @DisplayName("the firing ship's own hull first is OWN_HULL_OCCLUDED, for an engage and a re-check")
    void ownHullFirst() {
        solid(rig.source, new BlockCell(6, 1, 2));

        assertEquals(Optional.of(TractorFaultCode.OWN_HULL_OCCLUDED), engage(Optional.empty()).refusal());
        assertEquals(Optional.of(TractorFaultCode.OWN_HULL_OCCLUDED), recheck());
    }

    @ParameterizedTest
    @ValueSource(strings = {"water", "lava", "bubble_column", "fire", "soul_fire"})
    @DisplayName("what does not fill its cell is no hull: not in the line, not a hold, and not a cell to keep one by")
    void waterAndFireAreNoHull(String filling) {
        BlockTypeId runsIn = new BlockTypeId("minecraft", filling);
        BlockCell held = new BlockCell(0, 1, 2);

        put(rig.target, new BlockCell(-1, 1, 2), runsIn);
        Optional<BlockCell> latched = engage(Optional.empty()).latch().map(latch -> latch.cell());
        put(rig.source, new BlockCell(6, 1, 2), runsIn);
        Optional<TractorFaultCode> inHerOwnLine = recheck();
        put(rig.target, held, runsIn);
        boolean holds = line.attachmentSolid(rig.handle(rig.target), held);

        assertAll(
                () -> assertEquals(Optional.of(held), latched, "past what lies on the target's side, to her hull"),
                () -> assertEquals(Optional.empty(), inHerOwnLine, "what lies on her own deck is no hull in the line"),
                () -> assertFalse(holds, "a flooded hole holds nothing"));
    }

    @Test
    @DisplayName("another ship first latches it in boresight, and refuses LINE_OCCLUDED when another was designated")
    void anotherShipFirst() {
        ShipKey bystander = rig.addShip(15.0, TractorWorld.box(1, 3, 5), 10_000.0);

        assertEquals(bystander, engage(Optional.empty()).latch().orElseThrow().target().ship(),
                "in boresight the first hull on the line is the target");
        assertEquals(Optional.of(TractorFaultCode.LINE_OCCLUDED), engage(Optional.of(rig.target)).refusal(),
                "a beam aimed at one hull never grabs a bystander in front of it");
        assertEquals(bystander, engage(Optional.of(bystander)).latch().orElseThrow().target().ship());
        assertEquals(Optional.of(TractorFaultCode.LINE_OCCLUDED), recheck(), "a held link's line crossed");
    }

    @Test
    @DisplayName("the target's holding face first is TARGET_SHIELDED; a lowered face is not in the way")
    void targetShieldFirst() {
        fields.put(rig.target, field(new BlockCell(4, 1, 4), Set.of(ShieldRegion.values())));
        assertEquals(Optional.of(TractorFaultCode.TARGET_SHIELDED), engage(Optional.empty()).refusal());
        assertEquals(Optional.of(TractorFaultCode.TARGET_SHIELDED), engage(Optional.of(rig.target)).refusal());
        assertEquals(Optional.of(TractorFaultCode.TARGET_SHIELDED), recheck());

        fields.put(rig.target, field(new BlockCell(4, 1, 4), Set.of()));
        assertTrue(engage(Optional.empty()).latch().isPresent(), "shields block a tractor only while they hold");
        assertEquals(Optional.empty(), recheck());
    }

    @Test
    @DisplayName("a third party's holding face in front of the target is LINE_OCCLUDED")
    void thirdPartyShieldFirst() {
        // A hull well off the line whose field box still spans it: the field is met, the hull is not.
        ShipKey neighbour = rig.addShip(15.0, Map.of(new BlockCell(0, 0, 8), TractorWorld.STONE), 10_000.0);
        fields.put(neighbour, new ShieldFieldLookup.Field(new ShieldFieldGeometry(new ModelPoint(0.5, 1.5, 4.5),
                new ModelVector(2.0, 3.0, 6.0), 1.0e-6, 8.0,
                ShieldFieldGeometry.standard().interiorPolicy(), ShieldFieldGeometry.standard().outsidePolicy(),
                ShieldRegion.DEFAULT_TIE_ORDER), Set.of(ShieldRegion.values())));

        assertEquals(Optional.of(TractorFaultCode.LINE_OCCLUDED), engage(Optional.of(rig.target)).refusal());
        assertEquals(Optional.of(TractorFaultCode.LINE_OCCLUDED), recheck());
    }

    @Test
    @DisplayName("a crew's own shields never block its own beam, even with the emitter inside them")
    void ownShieldsNeverBlock() {
        fields.put(rig.source, field(new BlockCell(4, 0, 4), Set.of(ShieldRegion.values())));

        assertTrue(engage(Optional.empty()).latch().isPresent());
        assertEquals(Optional.empty(), recheck());
    }

    @Test
    @DisplayName("nothing on the line within range is NO_HULL_ON_LINE")
    void nothingOnTheLine() {
        TractorLineOfFire.Outcome outcome = line.engage(rig.handle(rig.source), rig.world.frameOf(rig.source), EMITTER,
                new ModelVector(0, 0, 1), RANGE, Optional.empty());

        assertEquals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE), outcome.refusal());
    }

    @Test
    @DisplayName("a destroyed latch re-latches within the radius on the same line, and is lost beyond it")
    void relatch() {
        BlockCell latched = new BlockCell(0, 1, 2);
        remove(rig.target, latched);
        assertTrue(!line.attachmentSolid(rig.handle(rig.target), latched));
        assertEquals(new BlockCell(1, 1, 2), line.relatch(rig.handle(rig.source), rig.world.frameOf(rig.source),
                EMITTER, rig.handle(rig.target), TARGET_CELL, 2.0).orElseThrow().cell(),
                "the next cell back along the same beam, within the radius");

        remove(rig.target, new BlockCell(1, 1, 2), new BlockCell(2, 1, 2));
        assertEquals(Optional.empty(), line.relatch(rig.handle(rig.source), rig.world.frameOf(rig.source),
                EMITTER, rig.handle(rig.target), TARGET_CELL, 2.0), "nothing of the target within two metres");
    }

    // ------------------------------------------------------------------ helpers

    private TractorLineOfFire.Outcome engage(Optional<ShipKey> designated) {
        return line.engage(rig.handle(rig.source), rig.world.frameOf(rig.source), EMITTER, TractorWorld.PLUS_X, RANGE,
                designated);
    }

    private Optional<TractorFaultCode> recheck() {
        return line.recheck(rig.handle(rig.source), rig.world.frameOf(rig.source), EMITTER, rig.handle(rig.target),
                TARGET_CELL);
    }

    private static ShieldFieldLookup.Field field(BlockCell hullMax, Set<ShieldRegion> holding) {
        return new ShieldFieldLookup.Field(ShieldFieldGeometry.fittedTo(
                BlockRegion.between(new BlockCell(0, 0, 0), hullMax), ShieldFieldGeometry.standard()), holding);
    }

    private long plan = 7_000L;

    private void solid(ShipKey ship, BlockCell cell) {
        put(ship, cell, TractorWorld.STONE);
    }

    private void put(ShipKey ship, BlockCell cell, BlockTypeId type) {
        rig.world.blocks().commit(new BlockMutationPlan(rig.handle(ship), new PlanId(plan++),
                List.of(new BlockMutation.SetBlock(cell, type)))).orElseThrow();
    }

    private void remove(ShipKey ship, BlockCell... cells) {
        List<BlockMutation> mutations = new java.util.ArrayList<>();
        for (BlockCell cell : cells) {
            mutations.add(new BlockMutation.RemoveBlock(cell));
        }
        rig.world.blocks().commit(new BlockMutationPlan(rig.handle(ship), new PlanId(plan++), mutations)).orElseThrow();
    }
}
