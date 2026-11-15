package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The USS Bastion's hard requirements (plan revision 4), checked against her real blueprint and the real game
 * rules — counts, arcs, magazines, shields, power and walkability — without a Minecraft server.
 */
class BastionHullTest {

    private static BastionHull.Build build;
    private static Map<BlockCell, dev.voidcraft.bootstrap.scenario.Blueprint.Placement> blocks;

    @BeforeAll
    static void buildHer() {
        build = BastionHull.build();
        blocks = build.ship.blocks();
    }

    private static int count(BlockTypeId type) {
        int n = 0;
        for (var p : blocks.values()) {
            if (p.type().equals(type)) {
                n++;
            }
        }
        return n;
    }

    private static BlockTypeId v(String path) {
        return new BlockTypeId("voidcraft", path);
    }

    @Test
    void sheCarriesEveryMandatedWeaponAndDefence() {
        assertEquals(4, count(v("spinal_mount_capital")), "spinals");
        assertEquals(24, count(v("beam_mount_capital")), "beams");
        assertEquals(96, count(v("phaser_array_capital")), "phasers");
        assertEquals(24, count(v("launcher_mount_capital")), "heavy tubes");
        assertEquals(48, count(v("pointdefense_mount_capital")), "point defense");
        assertEquals(196, BastionHull.weaponMounts(), "196 weapon mounts");
        assertEquals(48, count(v("launcher_magazine_capital")), "magazines");
        assertEquals(48, count(v("shield_emitter_capital")), "capital shield emitters");
        assertEquals(24, count(v("hull_field_emitter_capital")), "hull-field emitters");
        assertEquals(8, count(v("cloaking_device_capital")), "cloaks");
        assertEquals(6, count(v("tractor_emitter_capital")), "tractors");
        assertEquals(32, count(v("reactor_core_capital")), "reactors");
        assertEquals(192, count(v("main_engine_capital")), "main engines (128 aft + 64 retro)");
        assertEquals(136, count(v("lift_engine_capital")), "lift engines (56 keel + 80 attitude)");
        assertEquals(256, count(v("thruster_capital")), "thrusters");
        assertEquals(2, BastionHull.POD_BAYS.size(), "two escape-pod bays");
    }

    @Test
    void herMagazinesHold288HeavyTorpedoes() {
        int perMagazine = MagazineTuning.forKind(MunitionKind.TORPEDO, ComponentGrade.CAPITAL).capacity();
        assertEquals(288, count(v("launcher_magazine_capital")) * perMagazine);
    }

    /** B3's association half: every magazine feeds its own tube under ADR-0049's nearest-launcher rule. */
    @Test
    void everyMagazineFeedsItsOwnTube() {
        List<BlockCell> tubes = new ArrayList<>();
        for (BastionHull.Fitting f : BastionHull.exterior()) {
            if (f.kind().equals("launcher_mount_capital")) {
                tubes.add(f.cell());
            }
        }
        int[] fed = new int[tubes.size()];
        for (BastionHull.Fitting f : BastionHull.interiorTable()) {
            if (!f.kind().equals("launcher_magazine_capital")) {
                continue;
            }
            BlockCell m = f.cell();
            int best = -1;
            long bestD = Long.MAX_VALUE;
            for (int i = 0; i < tubes.size(); i++) {
                BlockCell t = tubes.get(i);
                long d = sq(t.x() - m.x()) + sq(t.y() - m.y()) + sq(t.z() - m.z());
                if (d < bestD || (d == bestD && lower(t, tubes.get(best)))) {
                    best = i;
                    bestD = d;
                }
            }
            assertEquals("T" + best, f.tag(), "magazine at " + m + " feeds tube " + best);
            fed[best]++;
        }
        for (int i = 0; i < fed.length; i++) {
            assertEquals(2, fed[i], "tube " + i + " has two magazines");
        }
    }

    private static boolean lower(BlockCell a, BlockCell b) {
        if (a.x() != b.x()) {
            return a.x() < b.x();
        }
        if (a.y() != b.y()) {
            return a.y() < b.y();
        }
        return a.z() < b.z();
    }

    private static long sq(long v) {
        return v * v;
    }

    /** B4: the live fitted field box (fitted to her own extent) still splits the emitters F12/A8/P8/S8/D6/V6. */
    @Test
    void herShieldEmittersClassifyOntoThePlannedFaces() {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockCell c : blocks.keySet()) {
            minX = Math.min(minX, c.x());
            minY = Math.min(minY, c.y());
            minZ = Math.min(minZ, c.z());
            maxX = Math.max(maxX, c.x());
            maxY = Math.max(maxY, c.y());
            maxZ = Math.max(maxZ, c.z());
        }
        ShieldFieldGeometry box = ShieldFieldGeometry.fittedTo(
                BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)),
                ShieldFieldGeometry.standard());
        Map<ShieldRegion, Integer> faces = new EnumMap<>(ShieldRegion.class);
        Map<String, ShieldRegion> planned = Map.of("FORE", ShieldRegion.FORWARD, "AFT", ShieldRegion.AFT,
                "PORT", ShieldRegion.PORT, "STBD", ShieldRegion.STARBOARD, "DORSAL", ShieldRegion.DORSAL,
                "VENTRAL", ShieldRegion.VENTRAL);
        for (BastionHull.Fitting f : BastionHull.interiorTable()) {
            if (f.kind().equals("shield_emitter_capital")) {
                ShieldRegion r = ShieldClassifier.classifyLocalPoint(box, f.cell().centreInModel()).orElseThrow();
                assertEquals(planned.get(f.tag()), r, "emitter at " + f.cell());
                faces.merge(r, 1, Integer::sum);
            }
        }
        assertEquals(Map.of(ShieldRegion.FORWARD, 12, ShieldRegion.AFT, 8, ShieldRegion.PORT, 8,
                ShieldRegion.STARBOARD, 8, ShieldRegion.DORSAL, 6, ShieldRegion.VENTRAL, 6), faces);
    }

    @Test
    void everyExteriorMountSitsInHerSkinAndFacesOutOfHer() {
        for (BastionHull.Fitting f : BastionHull.exterior()) {
            BlockCell c = f.cell();
            assertEquals(1, BastionHull.depth(c.x(), c.y(), c.z()), f + " is in her skin");
            BlockFacing out = f.facing();
            BlockCell ahead = new BlockCell(c.x() + out.stepX(), c.y() + out.stepY(), c.z() + out.stepZ());
            assertTrue(!blocks.containsKey(ahead), f + " faces open space");
        }
    }

    /** Fixed-axis weapons (spinal, beam, tube) fire along their facing; nothing of hers stands in that line. */
    @Test
    void herFixedAxisWeaponsHaveAClearLine() {
        for (BastionHull.Fitting f : BastionHull.exterior()) {
            if (!Set.of("spinal_mount_capital", "beam_mount_capital", "launcher_mount_capital").contains(f.kind())) {
                continue;
            }
            BlockFacing out = f.facing();
            for (int s = 1; s <= 200; s++) {
                BlockCell q = new BlockCell(f.cell().x() + out.stepX() * s, f.cell().y() + out.stepY() * s,
                        f.cell().z() + out.stepZ() * s);
                assertTrue(!blocks.containsKey(q), f + " is blocked at " + q);
            }
        }
    }

    @Test
    void herGridReachesEverythingAndCarriesHerPeakLoad() {
        assertEquals(List.of(), build.power.unreached(), "every powered fitting touches the grid");
        int conduits = count(PowerTypes.CONDUIT_BLOCK);
        int breakers = count(PowerTypes.BREAKER_BLOCK);
        int rating = OverloadMath.networkRating(conduits, breakers, ReactorTuning.defaults());
        // Plan R4.2: peak combat demand ~132.7 kW with every tube armed; the grid must carry that without stress.
        System.out.println("BASTION blocks=" + blocks.size() + " conduits=" + conduits + " breakers=" + breakers
                + " rating=" + rating);
        assertTrue(rating >= 132_700, "grid rating " + rating + " W from " + conduits + " conduits");
    }

    @Test
    void sheIsSmallerThanTheTempest() {
        assertTrue(blocks.size() < 243_709, "blocks " + blocks.size());
        for (BlockCell c : blocks.keySet()) {
            assertTrue(c.x() >= BastionHull.X_MIN && c.x() <= BastionHull.X_MAX && c.y() >= 0
                    && c.y() <= BastionHull.Y_MAX && c.z() >= BastionHull.Z_MIN && c.z() <= BastionHull.Z_MAX, "" + c);
        }
    }

    @Test
    void herBridgeHasEveryConsoleAndAMassiveViewscreen() {
        Set<BlockTypeId> bridge = new HashSet<>();
        for (BastionHull.Console c : BastionHull.CONSOLES) {
            if (c.station().equals("bridge")) {
                bridge.add(c.type());
            }
        }
        assertEquals(11, bridge.size(), "every console type on the bridge");
        assertEquals(51, BastionHull.CONSOLES.size(), "51 consoles ship-wide");
        assertEquals(21 * 4, count(v("viewscreen")));
        // The screen is framed in light, as the Endeavour's is, so it reads as the bridge's front wall.
        BlockTypeId light = v("light_strip");
        for (int y = BastionHull.SCREEN_LOW; y <= BastionHull.SCREEN_HIGH; y++) {
            assertEquals(light, blocks.get(new BlockCell(-BastionHull.SCREEN_HALF_WIDTH - 1, y, BastionHull.SCREEN_Z))
                    .type(), "screen frame, y " + y);
            assertEquals(light, blocks.get(new BlockCell(BastionHull.SCREEN_HALF_WIDTH + 1, y, BastionHull.SCREEN_Z))
                    .type(), "screen frame, y " + y);
        }
        for (int x = -BastionHull.SCREEN_HALF_WIDTH; x <= BastionHull.SCREEN_HALF_WIDTH; x++) {
            for (int y = BastionHull.SCREEN_LOW; y <= BastionHull.SCREEN_HIGH; y++) {
                var p = blocks.get(new BlockCell(x, y, BastionHull.SCREEN_Z));
                assertEquals(v("viewscreen"), p.type());
                assertEquals(BlockFacing.NORTH, p.facing().orElseThrow(), "the screen faces the bridge");
                assertTrue(!blocks.containsKey(new BlockCell(x, y, BastionHull.SCREEN_Z - 1)),
                        "nothing stands in front of the screen at " + x + "," + y);
            }
        }
    }

    @Test
    void sheIsLetGoOnceSheIsWhole() {
        var labels = SandboxScenario.bastion(new CrewedShip(BastionHull.SHIP_NAME)).stream()
                .map(ScenarioStep::label).toList();
        int built = labels.indexOf("bastion-built");
        int letGo = labels.indexOf("bastion-let-go");
        assertTrue(built >= 0 && letGo > built, "her streamed build's hold is released after she is built: " + labels);
    }

    // ---------------------------------------------------------------- walkability

    private static boolean solid(int x, int y, int z) {
        return blocks.containsKey(new BlockCell(x, y, z));
    }

    private static boolean stand(int x, int y, int z) {
        return BastionHull.inside(x, y, z) && !solid(x, y, z) && !solid(x, y + 1, z) && solid(x, y - 1, z);
    }

    /**
     * From the bridge a player can walk (stepping up at most one block, as the half-step stairs need) to every deck,
     * both engineering rooms, both airlocks' inner doors, the transporter room and both pod bays.
     */
    @Test
    void herInteriorIsWalkableToEveryDeckAndEveryKeySpace() {
        Set<BlockCell> seen = new HashSet<>();
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        BlockCell start = BastionHull.BRIDGE_STANDING;
        assertTrue(stand(start.x(), start.y(), start.z()), "the bridge standing cell is standable");
        queue.add(start);
        seen.add(start);
        int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            BlockCell c = queue.poll();
            for (int[] s : steps) {
                for (int dy = -1; dy <= 1; dy++) {
                    int x = c.x() + s[0];
                    int y = c.y() + dy;
                    int z = c.z() + s[1];
                    if (dy == 1 && solid(c.x(), c.y() + 2, c.z())) {
                        continue;
                    }
                    BlockCell n = new BlockCell(x, y, z);
                    if (!seen.contains(n) && stand(x, y, z)) {
                        seen.add(n);
                        queue.add(n);
                    }
                }
            }
        }
        for (int floor : BastionHull.FLOORS) {
            int deck = floor;
            assertTrue(seen.stream().anyMatch(c -> c.y() == deck + 1), "deck on floor " + floor + " is reachable");
        }
        assertTrue(seen.contains(new BlockCell(4, 5, -43)), "main engineering");
        assertTrue(seen.contains(new BlockCell(4, 10, 12)), "secondary engineering");
        assertTrue(seen.contains(new BlockCell(0, 15, -25)), "transporter room");
        assertTrue(seen.contains(new BlockCell(BastionHull.PORT_INNER_X - 1, BastionHull.AIRLOCK_FLOOR + 1,
                BastionHull.AIRLOCK_Z)), "port airlock");
        assertTrue(seen.contains(new BlockCell(-BastionHull.PORT_INNER_X, BastionHull.AIRLOCK_FLOOR + 1,
                BastionHull.AIRLOCK_Z)), "starboard airlock");
        for (HangarSite bay : BastionHull.POD_BAYS) {
            assertTrue(seen.contains(bay.dock()), bay.name() + " is reachable");
        }
    }

    @Test
    void sheIsInTheSandboxPickerAndTheSpawner() {
        assertTrue(new SandboxScenario().ships().contains(CommandShips.BASTION));
        assertTrue(ShipSpawnService.Kind.of("bastion").isPresent());
    }
}
