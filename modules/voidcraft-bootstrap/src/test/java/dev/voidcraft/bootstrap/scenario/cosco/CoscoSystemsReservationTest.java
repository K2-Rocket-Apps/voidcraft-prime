package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * What the plan reserves for the systems pass (M5b) is really there in the emitted hull: interior cells
 * left as air for their blocks, exterior mounts on her skin facing open space, every weapon mount's line
 * of fire clear of her own hull for 192 blocks with mounts looking along all six axes, a turbolift pad
 * with head room in every lobby on every deck, and gravity generators on two buses close enough that
 * every cell a player can stand in is covered by both.
 */
class CoscoSystemsReservationTest {

    private static final Set<CoscoLayout.ReservationKind> INTERIOR = EnumSet.of(CoscoLayout.ReservationKind.CONSOLE,
            CoscoLayout.ReservationKind.WARP_CORE, CoscoLayout.ReservationKind.REACTOR_CORE,
            CoscoLayout.ReservationKind.SHIELD_GENERATOR, CoscoLayout.ReservationKind.LIFE_SUPPORT,
            CoscoLayout.ReservationKind.GRAVITY_GENERATOR, CoscoLayout.ReservationKind.COMPUTER_CORE);

    private static final Set<CoscoLayout.ReservationKind> EXTERIOR = EnumSet.of(CoscoLayout.ReservationKind.PHASER,
            CoscoLayout.ReservationKind.POINT_DEFENSE, CoscoLayout.ReservationKind.TORPEDO_LAUNCHER,
            CoscoLayout.ReservationKind.SENSOR, CoscoLayout.ReservationKind.HULL_CAMERA,
            CoscoLayout.ReservationKind.MAIN_ENGINE, CoscoLayout.ReservationKind.RETRO_ENGINE,
            CoscoLayout.ReservationKind.LATERAL_ENGINE, CoscoLayout.ReservationKind.DORSAL_ENGINE,
            CoscoLayout.ReservationKind.RCS, CoscoLayout.ReservationKind.LIFT_ENGINE,
            CoscoLayout.ReservationKind.SHIELD_EMITTER, CoscoLayout.ReservationKind.BEAM,
            CoscoLayout.ReservationKind.SPINAL, CoscoLayout.ReservationKind.TRACTOR_EMITTER);

    /** What must see clear along its facing: every weapon, and the tractor emitters. */
    private static final Set<CoscoLayout.ReservationKind> WEAPONS = EnumSet.of(CoscoLayout.ReservationKind.PHASER,
            CoscoLayout.ReservationKind.POINT_DEFENSE, CoscoLayout.ReservationKind.TORPEDO_LAUNCHER,
            CoscoLayout.ReservationKind.BEAM, CoscoLayout.ReservationKind.SPINAL,
            CoscoLayout.ReservationKind.TRACTOR_EMITTER);

    private static final int LINE_OF_FIRE = 192;

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyReservationHoldsItsSystemBlockAndNoTwoShareACell(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoRaster raster = CoscoRaster.of(profile);
        Set<BlockCell> taken = new HashSet<>();
        for (CoscoLayout.Reservation r : raster.hull.layout().reservations()) {
            if (r.kind() == CoscoLayout.ReservationKind.WARP_CORE) {
                continue;
            }
            CoscoBlocks.Block block = raster.at(r.cell());
            assertNotNull(block, r.kind() + " " + r.label() + " at " + r.cell() + " holds a block");
            assertEquals(CoscoBlocks.Role.SYSTEM, block.role(), r.kind() + " " + r.label() + " holds " + block);
            assertTrue(taken.add(r.cell()), "two reservations claim " + r.cell());
            if (INTERIOR.contains(r.kind())) {
                assertTrue(r.zone() > 0, r.label() + " is inside a zone");
            }
        }
        for (CoscoLayout.ReservationKind kind : INTERIOR) {
            assertTrue(!raster.hull.layout().reservations(kind).isEmpty(), "she reserves " + kind);
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyTorpedoTubeHasItsMagazineInTheArmourBehindIt(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        Map<String, CoscoLayout.Reservation> tubes = new HashMap<>();
        layout.reservations(CoscoLayout.ReservationKind.TORPEDO_LAUNCHER).forEach(t -> tubes.put(t.label(), t));
        assertTrue(tubes.size() >= expect.tubes(),
                "torpedo tubes fore, aft, abeam, above and below: " + tubes.keySet());
        // ADR-0090 D8: a tube bears within 45 degrees of its facing, so a ship off any face needs a tube on it.
        Set<BlockFacing> faces = EnumSet.noneOf(BlockFacing.class);
        tubes.values().forEach(t -> faces.add(t.facing().orElseThrow()));
        assertEquals(EnumSet.allOf(BlockFacing.class), faces, "a tube looks out of every face: " + faces);
        Map<String, Integer> magazines = new HashMap<>();
        for (CoscoLayout.Reservation m : layout.reservations(CoscoLayout.ReservationKind.TORPEDO_MAGAZINE)) {
            CoscoLayout.Reservation tube = tubes.get(m.group());
            assertNotNull(tube, m.label() + " belongs to a tube");
            BlockCell t = tube.cell();
            int apart = Math.abs(t.x() - m.cell().x()) + Math.abs(t.y() - m.cell().y())
                    + Math.abs(t.z() - m.cell().z());
            assertTrue(apart <= 2, m.label() + " at " + m.cell() + " is right behind its tube at " + t);
            assertEquals(CoscoBlocks.Block.MAGAZINE, raster.at(m.cell()), m.label() + " is a capital magazine");
            assertEquals(CoscoBlocks.Block.LAUNCHER, raster.at(t), tube.label() + " is a capital tube");
            magazines.merge(m.group(), 1, Integer::sum);
        }
        assertEquals(tubes.keySet(), magazines.keySet(), "every tube has a magazine");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void bothBridgesHaveTheirSixConsolesAViewerAndAComputerStation(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoLayout layout = CoscoRaster.of(profile).hull.layout();
        Map<String, Set<String>> roles = new HashMap<>();
        for (CoscoLayout.Reservation r : layout.reservations(CoscoLayout.ReservationKind.CONSOLE)) {
            roles.computeIfAbsent(r.group(), g -> new TreeSet<>()).add(r.label());
            assertTrue(r.facing().isPresent() && r.access().isPresent(), r.label() + " faces its operator");
        }
        // Seven until the Lumen computer fit-out gave each bridge a Computer Station (ADR-0136 D3).
        Set<String> eight = new TreeSet<>(List.of("HELM", "TACTICAL", "CAPTAIN", "SCIENCE", "DAMAGE_CONTROL",
                "ENGINEERING", "VIEWSCREEN", "COMPUTER"));
        assertEquals(2, roles.size(), "a main and a battle bridge: " + roles.keySet());
        roles.forEach((bridge, found) -> assertEquals(eight, found, bridge + "'s consoles"));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void exteriorMountsSitOnHerSkinAndEveryWeaponHasALineOfFire(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoRaster raster = CoscoRaster.of(profile);
        Set<BlockFacing> weaponFacings = EnumSet.noneOf(BlockFacing.class);
        List<String> blocked = new ArrayList<>();
        for (CoscoLayout.Reservation r : raster.hull.layout().reservations()) {
            if (!EXTERIOR.contains(r.kind())) {
                continue;
            }
            BlockFacing out = r.facing().orElseThrow(() -> new AssertionError(r.label() + " has no facing"));
            assertNotNull(raster.at(r.cell()), r.kind() + " " + r.label() + " at " + r.cell() + " is on her skin");
            BlockCell front = r.cell().offset(out.stepX(), out.stepY(), out.stepZ());
            assertNull(raster.at(front), r.kind() + " " + r.label() + " faces open space");
            if (WEAPONS.contains(r.kind())) {
                weaponFacings.add(out);
                for (int step = 1; step <= LINE_OF_FIRE; step++) {
                    BlockCell c = r.cell().offset(out.stepX() * step, out.stepY() * step, out.stepZ() * step);
                    if (raster.at(c) != null) {
                        blocked.add(r.label() + " " + out + " hits " + raster.at(c) + " at " + c);
                        break;
                    }
                }
            }
        }
        assertTrue(blocked.isEmpty(), blocked.size() + " weapon mounts would hit her own hull: "
                + blocked.subList(0, Math.min(8, blocked.size())));
        assertEquals(EnumSet.allOf(BlockFacing.class), weaponFacings, "weapons look along all six axes");
        CoscoLayout layout = raster.hull.layout();
        assertTrue(layout.reservations(CoscoLayout.ReservationKind.MAIN_ENGINE).stream()
                .allMatch(r -> r.facing().orElseThrow() == BlockFacing.NORTH), "main engines face aft");
        assertTrue(layout.reservations(CoscoLayout.ReservationKind.LIFT_ENGINE).stream()
                .allMatch(r -> r.facing().orElseThrow() == BlockFacing.DOWN), "lift engines face down");
        assertTrue(layout.reservations(CoscoLayout.ReservationKind.RETRO_ENGINE).stream()
                .allMatch(r -> r.facing().orElseThrow() == BlockFacing.SOUTH), "retro engines exhaust forward");
        assertTrue(layout.reservations(CoscoLayout.ReservationKind.DORSAL_ENGINE).stream()
                .allMatch(r -> r.facing().orElseThrow() == BlockFacing.UP), "dorsal engines exhaust upward");
        assertTrue(layout.reservations(CoscoLayout.ReservationKind.LATERAL_ENGINE).stream()
                .allMatch(r -> r.facing().orElseThrow().stepX() != 0), "lateral engines exhaust to a side");
        assertTrue(layout.reservations(CoscoLayout.ReservationKind.SENSOR).size() >= 4, "sensors");
        assertTrue(layout.reservations(CoscoLayout.ReservationKind.RCS).size() >= 8, "RCS quads");
        // The heavy mounts: a spinal mount looking ahead, two capital beams and two tractor emitters
        // at each end.
        assertEquals(List.of(BlockFacing.SOUTH), facings(layout, CoscoLayout.ReservationKind.SPINAL), "spinal mount");
        assertEquals(expect.beamFacings(), facings(layout, CoscoLayout.ReservationKind.BEAM),
                "her beams, as many as her plan documents");
        assertEquals(expect.tractorFacings(), facings(layout, CoscoLayout.ReservationKind.TRACTOR_EMITTER),
                "her tractor emitters, as many as her plan documents");
        assertEquals(CoscoBlocks.Block.SPINAL_MOUNT,
                raster.at(layout.reservations(CoscoLayout.ReservationKind.SPINAL).get(0).cell()));
        assertTrue(layout.reservations(CoscoLayout.ReservationKind.PHASER).stream()
                .allMatch(r -> raster.at(r.cell()) == CoscoBlocks.Block.PHASER_ARRAY), "her arrays are phaser arrays");
    }

    private static List<BlockFacing> facings(CoscoLayout layout, CoscoLayout.ReservationKind kind) {
        return layout.reservations(kind).stream().map(r -> r.facing().orElseThrow())
                .sorted(java.util.Comparator.comparingInt(f -> -f.stepZ())).toList();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyDeckHasTurboliftPadsWithHeadRoomLabelledByDeck(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        CoscoWalk walk = new CoscoWalk(raster);
        Map<Integer, Set<String>> banksByDeck = new HashMap<>();
        for (CoscoLayout.LiftBank bank : layout.liftBanks()) {
            Set<Integer> decks = new HashSet<>();
            for (CoscoLayout.Reservation pad : bank.pads()) {
                assertEquals(CoscoLayout.ReservationKind.TURBOLIFT_PAD, pad.kind());
                assertEquals(bank.name(), pad.group(), pad.label() + " names its bank");
                int deck = layout.deckNumber(pad.cell().y());
                assertTrue(pad.label().startsWith("Deck " + deck + " "), pad.label() + " is labelled by its deck");
                CoscoBlocks.Block floor = raster.at(pad.cell());
                assertTrue(floor != null && walk.solidAt(pad.cell().x(), pad.cell().y(), pad.cell().z()),
                        pad.label() + " stands on the deck: " + floor);
                for (int above = 1; above <= 2; above++) {
                    assertTrue(walk.passableAt(pad.cell().x(), pad.cell().y() + above, pad.cell().z()),
                            pad.label() + " has two clear cells over it");
                }
                decks.add(deck);
                banksByDeck.computeIfAbsent(deck, d -> new TreeSet<>()).add(bank.name());
            }
            assertTrue(decks.size() >= 2, bank.name() + " stops at two decks at least");
        }
        for (CoscoLayout.Deck deck : layout.decks()) {
            if (HullExpectations.of(profile).liftlessDecks().contains(deck.number())) {
                assertFalse(banksByDeck.containsKey(deck.number()), "deck " + deck.number()
                        + " is named as having no turbolift, so the name must be true");
                continue;
            }
            assertTrue(banksByDeck.containsKey(deck.number()), "deck " + deck.number() + " has a turbolift");
            if (deck.parts().contains(CoscoShape.Region.SAUCER)) {
                assertTrue(banksByDeck.get(deck.number()).size() >= 2,
                        "saucer deck " + deck.number() + " has banks fore and aft: " + banksByDeck.get(deck.number()));
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyCellAPlayerCanStandInHasGravityFromBothBuses(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        List<BlockCell> busA = new ArrayList<>();
        List<BlockCell> busB = new ArrayList<>();
        for (CoscoLayout.Reservation r : layout.reservations(CoscoLayout.ReservationKind.GRAVITY_GENERATOR)) {
            ("A".equals(r.group()) ? busA : busB).add(r.cell());
            assertTrue("A".equals(r.group()) || "B".equals(r.group()), r.label() + " is on bus A or B");
        }
        CoscoWalk walk = new CoscoWalk(raster);
        walk.walkFrom(layout.airlocks().get(0).padStanding());
        // The field a capital generator really projects, from the ratings the simulation runs.
        long radius = GravityGeneratorTypes.tuningFor(ComponentGrade.CAPITAL).radiusBlocks();
        long r2 = radius * radius;
        for (CoscoLayout.Reservation r : layout.reservations(CoscoLayout.ReservationKind.GRAVITY_GENERATOR)) {
            assertEquals(CoscoBlocks.Block.GRAVITY_GENERATOR, raster.at(r.cell()),
                    r.label() + " is a capital generator");
        }
        int checked = 0;
        List<String> bare = new ArrayList<>();
        for (int index : walk.reachedCells()) {
            BlockCell cell = walk.cellOf(index);
            if (layout.zoneOf(cell.x(), cell.y(), cell.z()) == 0) {
                continue;
            }
            checked++;
            if ((!covered(cell, busA, r2) || !covered(cell, busB, r2)) && bare.size() < 5) {
                bare.add(cell.toString());
            }
        }
        assertTrue(checked > expect.minWalkableCells(), "the walk covers her decks: " + checked);
        assertTrue(bare.isEmpty(), "cells a player stands in without gravity from both buses: " + bare);
    }

    private static boolean covered(BlockCell cell, List<BlockCell> generators, long r2) {
        for (BlockCell g : generators) {
            long dx = g.x() - cell.x();
            long dy = g.y() - cell.y();
            long dz = g.z() - cell.z();
            if (dx * dx + dy * dy + dz * dz <= r2) {
                return true;
            }
        }
        return false;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theWarpCoreStandsInItsShaftAndTheShaftAboveItIsClear(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoLayout layout = raster.hull.layout();
        Set<Integer> levels = new TreeSet<>();
        int cores = 0;
        for (CoscoLayout.Reservation r : layout.reservations(CoscoLayout.ReservationKind.WARP_CORE)) {
            levels.add(r.cell().y());
            CoscoBlocks.Block block = raster.at(r.cell());
            if (block == CoscoBlocks.Block.REACTOR_CORE) {
                cores++;
            }
            assertTrue(block == null || block == CoscoBlocks.Block.REACTOR_CORE || block == CoscoBlocks.Block.CONDUIT
                    || block == CoscoBlocks.Block.SEA_LANTERN || block == CoscoBlocks.Block.CATWALK,
                    "the core's shaft holds only the core at " + r.cell() + ": " + block);
        }
        int low = levels.stream().min(Integer::compare).orElseThrow();
        int high = levels.stream().max(Integer::compare).orElseThrow();
        assertEquals(high - low + 1, levels.size(), "the core column is unbroken from " + low + " to " + high);
        assertTrue(high - low >= 3 * CoscoSpec.DECK_PITCH, "it rises through at least three decks");
        assertEquals(CoscoSystems.WARP_CORE_RING * CoscoSystems.WARP_CORE_LEVELS, cores,
                "a ring of twelve capital cores on each level, less its seam");
    }
}
