package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0072 D8 / ADR-0002 G7: the server spends at most {@code lineChecksPerTick} (8) line walks a
 * tick on tractors, across every ship, and the rotating cursor starves no link — issue #275's
 * performance requirement.
 *
 * <p>Two hulls, one either side of a shared target, each with eight emitters on it: sixteen engages
 * asked for in one tick, and then sixteen held links all due for a re-check in the same tick. Each tick
 * must walk no more than eight lines; the engages beyond the budget wait rather than fail; and when the
 * target raises its shields every one of the sixteen links is found blocked and let go within the
 * re-check interval, the grace, and the two ticks the budget needs to reach all of them.
 */
class TractorLineCheckBudgetTest {

    private static final TractorBehaviour BEHAVIOUR = TractorBehaviour.DEFAULT;

    @Test
    @DisplayName("sixteen engages and sixteen due re-checks never walk more than eight lines a tick, and none starves")
    void theServerWideBudgetHoldsAndNoLinkStarves() {
        boolean[] raised = {false};
        ShipKey[] shielded = new ShipKey[1];
        TractorWorld rig = new TractorWorld(ship -> raised[0] && ship.equals(shielded[0])
                ? Optional.of(new ShieldFieldLookup.Field(ShieldFieldGeometry.fittedTo(
                        BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(4, 1, 4)),
                        ShieldFieldGeometry.standard()), Set.of(ShieldRegion.values())))
                : Optional.empty(), false);
        shielded[0] = rig.target;
        // The second source mirrors the first on the target's far side, its emitters pointing -X.
        ShipKey far = rig.addShip(60.0, TractorWorld.box(5, 1, 5), TractorWorld.SOURCE_MASS);
        List<ComponentKey> near = eightEmitters(rig, rig.source, 4, TractorWorld.PLUS_X);
        List<ComponentKey> across = eightEmitters(rig, far, 0, new ModelVector(-1, 0, 0));

        for (ComponentKey emitter : near) {
            engage(rig, rig.source, emitter);
        }
        for (ComponentKey emitter : across) {
            engage(rig, far, emitter);
        }
        assertEquals(BEHAVIOUR.lineChecksPerTick(), 8, "the budget this test holds the system to");

        rig.tick();
        assertEquals(8, rig.tractors.lineChecksLastTick(), "the first tick spends the whole budget");
        assertEquals(8, booting(rig, far), "eight acquired their hull and boot; the other eight wait, unrefused");
        assertTrue(rig.events.stream().noneMatch(event -> event.kind() == TractorLinkHook.Kind.REFUSED),
                "an engage the budget did not reach is not a refusal: " + rig.events);
        rig.tick();
        assertTrue(rig.tractors.lineChecksLastTick() <= 8);
        assertEquals(16, booting(rig, far), "the rest acquired theirs the next tick");
        // Tractor v2: while they boot and charge, each aim is walked again every few ticks inside the same budget.
        int charging = 0;
        for (int tick = 0; tick < 100 && rig.tractors.linkCount() < 16; tick++) {
            rig.tick();
            charging = Math.max(charging, rig.tractors.lineChecksLastTick());
        }
        assertEquals(16, rig.tractors.linkCount(), "all sixteen latched after the cold start: " + rig.events);
        assertTrue(charging <= 8, "aim checks while charging stay inside the budget: peak " + charging);
        assertTrue(charging > 0, "charging aims are walked again at all");

        int peak = 0;
        for (int tick = 0; tick < 3 * BEHAVIOUR.lineCheckIntervalTicks(); tick++) {
            rig.tick();
            peak = Math.max(peak, rig.tractors.lineChecksLastTick());
        }
        assertTrue(peak <= 8, "held links' re-checks stay inside the budget: peak " + peak);
        assertTrue(peak > 0, "held links are re-checked at all");

        raised[0] = true;
        long raisedAt = rig.world.tick().tick();
        int bound = BEHAVIOUR.lineCheckIntervalTicks() + BEHAVIOUR.occlusionGraceTicks() + 4;
        for (int tick = 0; tick < bound && rig.tractors.linkCount() > 0; tick++) {
            rig.tick();
            assertTrue(rig.tractors.lineChecksLastTick() <= 8, "tick " + tick + " walked "
                    + rig.tractors.lineChecksLastTick());
        }
        List<TractorLinkHook.Event> ends = rig.events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED).toList();
        assertEquals(16, ends.size(), "every link was re-checked and let go within " + bound + " ticks of "
                + raisedAt + "; " + rig.tractors.linkCount() + " still held");
        for (TractorLinkHook.Event end : ends) {
            assertEquals(Optional.of(TractorFaultCode.TARGET_SHIELDED), end.code(), end.toString());
        }
    }

    private static long booting(TractorWorld rig, ShipKey far) {
        long count = 0;
        for (ShipKey ship : List.of(rig.source, far)) {
            count += rig.tractors.emitterSamples(ship, rig.world.tick()).stream()
                    .filter(sample -> sample.phase() == dev.voidcraft.model.tractor.TractorEmitterPhase.BOOTING)
                    .count();
        }
        return count;
    }

    private static List<ComponentKey> eightEmitters(TractorWorld rig, ShipKey ship, int x, ModelVector forward) {
        List<ComponentKey> emitters = new ArrayList<>();
        for (int y = 0; y <= 1 && emitters.size() < 8; y++) {
            for (int z = 0; z <= 4 && emitters.size() < 8; z++) {
                emitters.add(rig.installEmitter(ship, new BlockCell(x, y, z), forward));
            }
        }
        return emitters;
    }

    private static void engage(TractorWorld rig, ShipKey ship, ComponentKey emitter) {
        assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(ship), emitter, TractorMode.HOLD,
                TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick()).isApplied());
    }
}
