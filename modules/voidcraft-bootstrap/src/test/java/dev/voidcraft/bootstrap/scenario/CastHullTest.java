package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADR-0138's hulls and refits, without a world: every ship a role offers is one the catalog can name; every refit
 * emitter was air, is fed by conduit, and looks out past every block of its own hull; the default casts lay out
 * exactly as the scenarios were written; and no two pads of any offered cast are laid over each other.
 */
class CastHullTest {

    @Test
    void everyShipARoleOffersIsAHullOfTheCatalog() {
        for (ScenarioDefinition scenario : List.of(new TowScenario(), new CaptureScenario(hangars()),
                new DogfightScenario())) {
            for (ScenarioRole role : scenario.roles()) {
                for (ShipOption option : role.options()) {
                    assertEquals(option, CastHull.byId(option.id()).orElseThrow().option(),
                            scenario.id() + " " + role.id() + " " + option.id());
                }
            }
        }
    }

    @Test
    void theEndeavoursTowRefitSeesOutAndIsFed() {
        Blueprint stock = EndeavourHull.blueprint();
        Blueprint refit = TowScenario.towEndeavour();
        assertRefitEmitter(stock, refit, TowScenario.ENDEAVOUR_STERN_EMITTER, BlockFacing.NORTH);
        assertRefitEmitter(stock, refit, TowScenario.ENDEAVOUR_BOW_EMITTER, BlockFacing.SOUTH);
        assertRefitEmitter(stock, refit, TowScenario.ENDEAVOUR_PORT_EMITTER, BlockFacing.EAST);
    }

    @Test
    void theStrakesCaptureRefitHangsUnderHerKeelLookingDownAndIsFed() {
        Blueprint stock = StrakeHull.blueprint();
        Blueprint refit = CaptureScenario.strake();
        for (BlockCell emitter : List.of(CaptureScenario.STRAKE_LIGHT_EMITTER, CaptureScenario.STRAKE_CAPITAL_EMITTER,
                CaptureScenario.STRAKE_SECOND_CAPITAL_EMITTER)) {
            assertRefitEmitter(stock, refit, emitter, BlockFacing.DOWN);
            assertEquals(PowerTypes.CONDUIT_BLOCK, refit.blocks().get(emitter.offset(0, 1, 0)).type(),
                    "the keel cell over " + emitter + " carries the spine's power down to it");
        }
    }

    private static void assertRefitEmitter(Blueprint stock, Blueprint refit, BlockCell emitter, BlockFacing facing) {
        assertNull(stock.blocks().get(emitter), emitter + " was air on the stock hull");
        Blueprint.Placement placed = refit.blocks().get(emitter);
        assertTrue(placed.type().path().startsWith(TractorTypes.EMITTER_BLOCK.path()),
                emitter + " is an emitter: " + placed);
        assertEquals(facing, placed.facing().orElseThrow(), emitter + " looks " + facing);
        boolean fed = false;
        for (BlockFacing side : BlockFacing.values()) {
            Blueprint.Placement next = refit.blocks().get(step(emitter, side, 1));
            fed |= next != null && next.type().equals(PowerTypes.CONDUIT_BLOCK);
        }
        assertTrue(fed, emitter + " touches conduit");
        for (int distance = 1; distance <= 64; distance++) {
            assertNull(refit.blocks().get(step(emitter, facing, distance)),
                    emitter + " looks " + facing + " into its own hull " + distance + " cells out");
        }
    }

    private static BlockCell step(BlockCell cell, BlockFacing facing, int distance) {
        return switch (facing) {
            case NORTH -> cell.offset(0, 0, -distance);
            case SOUTH -> cell.offset(0, 0, distance);
            case EAST -> cell.offset(distance, 0, 0);
            case WEST -> cell.offset(-distance, 0, 0);
            case UP -> cell.offset(0, distance, 0);
            case DOWN -> cell.offset(0, -distance, 0);
        };
    }

    @Test
    void theDefaultTowLaysOutAsItWasWritten() {
        TowScenario.Layout layout = TowScenario.Layout.of(TowScenario.Cast.DEFAULT);

        assertEquals(TowScenario.DRONE_DZ, layout.towedDz());
        assertEquals(TowScenario.CORVETTE_DZ, layout.runnerDz());
        assertEquals(TowScenario.BASTION_DX, layout.shieldedDx());
        assertEquals(0, layout.shieldedDz());
        assertArrayEquals(new int[] {-12, -110, 12, 24}, layout.towerPad());
        assertArrayEquals(new int[] {-8, 26, 8, 118}, layout.runnerPad());
        assertArrayEquals(new int[] {TowScenario.BASTION_DX - 10, -11, TowScenario.BASTION_DX + 10, 11},
                layout.shieldedPad());
        assertEquals(new TowScenario().arena(), layout.arena());
    }

    @Test
    void theDefaultCaptureLaysOutAsItWasWritten() {
        CaptureScenario.Layout layout = CaptureScenario.Layout.of(CaptureScenario.Cast.DEFAULT);

        assertEquals(CaptureScenario.CORVETTE_DZ, layout.corvetteDz());
        assertArrayEquals(new int[] {-14, -90, 14, 158}, layout.lane());
        assertArrayEquals(new int[] {CaptureScenario.BASTION_DX - 10, CaptureScenario.BASTION_DZ - 11,
                CaptureScenario.BASTION_DX + 10, CaptureScenario.BASTION_DZ + 11}, layout.shieldedPad());
        assertEquals(CaptureScenario.BASTION_TOP, layout.shieldedTop());
        assertEquals(new CaptureScenario(hangars()).arena(), layout.arena());
    }

    @Test
    void noTwoPadsOfAnyTowCastOverlapAndEveryOneIsInsideTheArena() {
        TowScenario tow = new TowScenario();
        for (TowScenario.Cast cast : casts(tow.roles(), parts -> new TowScenario.Cast(parts.get(0), parts.get(1),
                parts.get(2), parts.get(3)))) {
            TowScenario.Layout layout = TowScenario.Layout.of(cast);
            assertApart(cast.toString(), layout.arena(), layout.towerPad(), layout.runnerPad(), layout.shieldedPad());
        }
    }

    @Test
    void noTwoPadsOfAnyCaptureCastOverlapAndEveryOneIsInsideTheArena() {
        CaptureScenario capture = new CaptureScenario(hangars());
        int[] tender = {CaptureScenario.TENDER_DX - 15, -19, CaptureScenario.TENDER_DX + 9, 5};
        int[] apron = {CaptureScenario.TENDER_DX - 10, -44, CaptureScenario.TENDER_DX + 10, -20};
        for (CaptureScenario.Cast cast : casts(capture.roles(), parts -> new CaptureScenario.Cast(parts.get(0),
                parts.get(1), parts.get(2)))) {
            CaptureScenario.Layout layout = CaptureScenario.Layout.of(cast);
            assertApart(cast.toString(), layout.arena(), layout.lane(), layout.shieldedPad(), tender, apron);
        }
    }

    @Test
    void aCapturerWithMoreEnginesOpensThemLessForTheSameForce() {
        assertEquals(CaptureScenario.TURN_THROTTLE_PERCENT,
                CaptureScenario.throttleFor(CaptureScenario.TURN_FORCE_NEWTONS, EndeavourHull.MAIN_ENGINES.size()));
        assertEquals(CaptureScenario.CARRY_THROTTLE_PERCENT,
                CaptureScenario.throttleFor(CaptureScenario.CARRY_FORCE_NEWTONS, EndeavourHull.MAIN_ENGINES.size()));
        assertEquals(CaptureScenario.THROTTLE_STEP_PERCENT,
                CaptureScenario.throttleFor(CaptureScenario.STEP_FORCE_NEWTONS, EndeavourHull.MAIN_ENGINES.size()));
        assertTrue(CaptureScenario.throttleFor(CaptureScenario.CARRY_FORCE_NEWTONS, StrakeHull.MAIN_ENGINES.size())
                < CaptureScenario.CARRY_THROTTLE_PERCENT);
    }

    @Test
    void twoOfTheSameHullAreTold() {
        assertEquals(List.of("Endeavour", "Corvette", "Endeavour 2"),
                CastHull.names(List.of(CastHull.ENDEAVOUR, CastHull.CORVETTE, CastHull.ENDEAVOUR)));
    }

    @Test
    void anUnshieldedHullKeepsEveryOtherBlock() {
        Blueprint stock = EndeavourHull.blueprint();
        Blueprint bare = CastHull.unshielded(stock);
        assertEquals(stock.size(), bare.size());
        assertFalse(bare.blocks().values().stream().anyMatch(placed -> placed.type().path().startsWith(
                "shield_emitter")), "no shield emitter is left");
        assertFalse(CastHull.withoutShields(CastHull.ENDEAVOUR.fitted()).components().containsKey(
                dev.voidcraft.domain.shield.ShieldEmitterTypes.EMITTER));
    }

    private static <T> List<T> casts(List<ScenarioRole> roles, java.util.function.Function<List<CastHull>, T> make) {
        List<List<CastHull>> all = new ArrayList<>();
        all.add(List.of());
        for (ScenarioRole role : roles) {
            List<List<CastHull>> next = new ArrayList<>();
            for (List<CastHull> partial : all) {
                for (ShipOption option : role.options()) {
                    List<CastHull> grown = new ArrayList<>(partial);
                    grown.add(CastHull.byId(option.id()).orElseThrow());
                    next.add(grown);
                }
            }
            all = next;
        }
        return all.stream().map(make).toList();
    }

    private static void assertApart(String cast, ArenaPlan arena, int[]... pads) {
        for (int i = 0; i < pads.length; i++) {
            int[] a = pads[i];
            assertTrue(a[0] >= arena.minDx() && a[2] <= arena.maxDx() && a[1] >= arena.minDz()
                    && a[3] <= arena.maxDz(), cast + ": pad " + i + " outside " + arena);
            for (int j = i + 1; j < pads.length; j++) {
                int[] b = pads[j];
                boolean overlap = a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3];
                assertFalse(overlap, cast + ": pads " + i + " and " + j + " overlap: "
                        + java.util.Arrays.toString(a) + " " + java.util.Arrays.toString(b));
            }
        }
    }

    private static HangarService hangars() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        return new HangarService(harness.systems, stage, harness.world.locator(), harness.world.proximity(),
                () -> true, player -> true);
    }
}
