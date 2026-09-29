package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorDiscoveryRules;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #274 end to end through the fake Ship API: a placed {@code voidcraft:tractor_emitter} is
 * discovered as exactly one emitter along its facing, a rotation re-axes it, breaking it removes
 * exactly that component (and ends its link as {@code EMITTER_DESTROYED}), and a placed emitter
 * latches and pulls exactly as the fixture-installed one {@code TractorFakeShipIntegrationTest} flies —
 * the parity oracle that kept the placed-weapon path honest in ADR-0049.
 */
class TractorEmitterPlacementIntegrationTest {

    private static final BlockCell SECOND_CELL = new BlockCell(0, 1, 2);

    private final TractorWorld rig = new TractorWorld(ShieldFieldLookup.none(), false);
    private final IncrementalComponentDiscovery discovery;
    private long plan = 900L;

    TractorEmitterPlacementIntegrationTest() {
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        TractorDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(
                rig.registry, rules, rig.world.blocks(), rig.world.lifecycle());
        // Discovery tracks a ship from its lifecycle, as a real server's reload does.
        rig.world.suspend(rig.source);
        rig.world.reload(rig.source);
        drainDiscovery();
    }

    @Test
    @DisplayName("placing an emitter authors exactly one emitter whose beam axis is the block's facing")
    void placingAuthorsExactlyOneEmitterAlongItsFacing() {
        assertTrue(rig.registry.byCapability(rig.source, TractorTypes.TRACTOR_EMITTER).isEmpty());

        place(TractorWorld.EMITTER_CELL, BlockFacing.EAST);

        ComponentRecord authored = onlyEmitter();
        assertEquals(TractorTypes.EMITTER, authored.typeId());
        assertEquals(TractorWorld.EMITTER_CELL, authored.placement().cell());
        assertEquals(TractorWorld.PLUS_X, authored.placement().forward(), "facing east must reach toward +X");
        assertEquals(TractorEmitterExtension.initial(TractorTypes.EMITTER),
                authored.extension().orElseThrow());
        TractorViews.Emitter view = rig.tractors.emittersOf(rig.source).get(0);
        assertEquals(authored.key(), view.emitter(), "the tractor system sees the placed emitter");
        assertEquals("standard", view.grade());
    }

    @Test
    @DisplayName("rotating a placed emitter re-authors it along the new axis, still exactly one")
    void rotatingReAxesTheOneEmitter() {
        place(TractorWorld.EMITTER_CELL, BlockFacing.NORTH);
        ComponentRecord before = onlyEmitter();
        assertEquals(new ModelVector(0, 0, -1), before.placement().forward());

        place(TractorWorld.EMITTER_CELL, BlockFacing.UP);

        ComponentRecord after = onlyEmitter();
        assertEquals(new ModelVector(0, 1, 0), after.placement().forward());
        assertNotEquals(before.key(), after.key(), "placement is immutable; a rotation is a new component");
        assertFalse(rig.registry.get(before.key(), rig.source).isAvailable(), "the old axis is gone");
    }

    @Test
    @DisplayName("rotating a hot, tripped emitter keeps its heat, its trip, its strength and its tow length: a turn"
            + " is not a way to cool a beam")
    void rotatingKeepsTheEmittersState() {
        place(TractorWorld.EMITTER_CELL, BlockFacing.NORTH);
        ComponentRecord before = onlyEmitter();
        TractorEmitterExtension hot = ((TractorEmitterExtension) before.extension().orElseThrow())
                .withHeat(870, true).withStrength(400).withTowLength(300);
        rig.registry.update(before.key(), rig.source, before.revision(), before.health(), before.operatingState(),
                Optional.of(hot), ComponentCause.EXPLICIT_MUTATION, rig.world.tick()).orElseThrow();

        place(TractorWorld.EMITTER_CELL, BlockFacing.UP);

        ComponentRecord after = onlyEmitter();
        assertNotEquals(before.key(), after.key(), "still a new component along the new axis");
        assertEquals(hot, after.extension().orElseThrow(), "the turned emitter is as hot and as tripped as before");
        TractorViews.Emitter view = rig.tractors.emittersOf(rig.source).get(0);
        assertEquals(870.0, view.heat(), 0.0);
        assertTrue(view.tripped());
        assertEquals(400, view.strengthPermille());
        assertEquals(30.0, view.towLengthSetting(), 1e-9);
    }

    @Test
    @DisplayName("breaking one of two emitters removes exactly that one")
    void breakingRemovesExactlyThatEmitter() {
        place(TractorWorld.EMITTER_CELL, BlockFacing.EAST);
        place(SECOND_CELL, BlockFacing.WEST);
        List<ComponentRecord> both = rig.registry.byCapability(rig.source, TractorTypes.TRACTOR_EMITTER);
        assertEquals(2, both.size());
        ComponentRecord kept = both.stream()
                .filter(record -> record.placement().cell().equals(SECOND_CELL)).findFirst().orElseThrow();

        remove(TractorWorld.EMITTER_CELL);

        List<ComponentRecord> left = rig.registry.byCapability(rig.source, TractorTypes.TRACTOR_EMITTER);
        assertEquals(1, left.size());
        assertEquals(kept.key(), left.get(0).key(), "the other emitter must be untouched");
        assertEquals(1, rig.tractors.emittersOf(rig.source).size());
    }

    @Test
    @DisplayName("breaking a latched emitter ends its link as EMITTER_DESTROYED and stops the pull")
    void breakingALatchedEmitterEndsItsLink() {
        place(TractorWorld.EMITTER_CELL, BlockFacing.EAST);
        rig.emitter = onlyEmitter().key();
        assertTrue(rig.command(TractorMode.HOLD).isApplied());
        rig.tick();
        rig.world.setVelocities(rig.target, new WorldVector(1.0, 0, 0), WorldVector.ZERO);
        rig.ticks(3);
        assertTrue(rig.propulsion.lastPublishedExternal(rig.target).isPresent(), "the placed beam never pulled");

        remove(TractorWorld.EMITTER_CELL);
        rig.tick();

        List<TractorLinkHook.Event> ends = rig.events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED).toList();
        assertEquals(1, ends.size());
        assertEquals(TractorFaultCode.EMITTER_DESTROYED, ends.get(0).code().orElseThrow());
        assertTrue(rig.propulsion.lastPublishedExternal(rig.target).isEmpty(), "a broken emitter still pulls");
        assertTrue(rig.tractors.emittersOf(rig.source).isEmpty());
    }

    @Test
    @DisplayName("a placed emitter latches in boresight and pulls exactly as the fixture-installed one does")
    void placedMatchesTheFixtureOracle() {
        place(TractorWorld.EMITTER_CELL, BlockFacing.EAST);
        rig.emitter = onlyEmitter().key();
        TractorWorld oracle = new TractorWorld();

        for (TractorWorld each : List.of(rig, oracle)) {
            assertTrue(each.command(TractorMode.HOLD).isApplied());
            each.tick();
            each.world.setVelocities(each.target, new WorldVector(1.0, 0, 0), WorldVector.ZERO);
            each.ticks(10);
        }

        TractorViews.Link placed = linkOf(rig);
        TractorViews.Link installed = linkOf(oracle);
        assertEquals(installed.target(), placed.target());
        assertEquals(installed.attachmentCell(), placed.attachmentCell(), "the same boresight latch point");
        assertEquals(installed.holdLength(), placed.holdLength(), 1e-9);
        assertEquals(installed.beamLength(), placed.beamLength(), 1e-9);
        assertWrenchEquals(installed.onTarget(), placed.onTarget());
        assertWrenchEquals(installed.onSource(), placed.onSource());
        assertTrue(placed.onTarget().forceNewtons().length() > 0.0, "the placed beam did real work");
    }

    private static TractorViews.Link linkOf(TractorWorld world) {
        TractorViews.Emitter emitter = world.tractors.emittersOf(world.source).get(0);
        return emitter.link().orElseThrow(() -> new AssertionError("no link: last fault " + emitter.lastFault()));
    }

    private static void assertWrenchEquals(Wrench expected, Wrench actual) {
        assertEquals(0.0, expected.forceNewtons().minus(actual.forceNewtons()).length(),
                1e-9 * Math.max(1.0, expected.forceNewtons().length()), "force " + actual + " vs " + expected);
        assertEquals(0.0, expected.torqueNewtonMetres().minus(actual.torqueNewtonMetres()).length(),
                1e-9 * Math.max(1.0, expected.torqueNewtonMetres().length()), "torque " + actual + " vs " + expected);
    }

    private ComponentRecord onlyEmitter() {
        List<ComponentRecord> emitters = rig.registry.byCapability(rig.source, TractorTypes.TRACTOR_EMITTER);
        assertEquals(1, emitters.size(), "expected exactly one tractor emitter, got " + emitters.size());
        return emitters.get(0);
    }

    private void place(BlockCell cell, BlockFacing facing) {
        rig.world.placeOriented(rig.source, cell, TractorTypes.EMITTER_BLOCK, facing);
        drainDiscovery();
    }

    private void remove(BlockCell cell) {
        rig.world.blocks().commit(new BlockMutationPlan(rig.handle(rig.source), new PlanId(plan++),
                List.of(new BlockMutation.RemoveBlock(cell)))).orElseThrow();
        drainDiscovery();
    }

    private void drainDiscovery() {
        int passes = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(rig.world.tick(), 64);
            if (++passes > 10_000) {
                throw new AssertionError("discovery did not converge");
            }
        }
    }
}
