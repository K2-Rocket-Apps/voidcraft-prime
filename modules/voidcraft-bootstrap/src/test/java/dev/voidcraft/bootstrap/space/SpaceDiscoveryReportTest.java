package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.content.VesselRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.replication.space.SpaceSkyService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The lines {@code scripts/space-discovery-smoke.sh} parses are pinned here, exactly. */
class SpaceDiscoveryReportTest {

    private static final ActorKey ALICE = new ActorKey(11);
    private static final ActorKey BOB = new ActorKey(12);
    private static final CelestialKey CURRENT = new CelestialKey("voidcraft", "cradle_current");
    private static final CelestialKey OTHER = new CelestialKey("voidcraft", "other_current");

    private static SpaceSkyService.DiscoveryReport report() {
        Map<ActorKey, List<CelestialKey>> byPlayer = new LinkedHashMap<>();
        byPlayer.put(ALICE, List.of(CURRENT, OTHER));
        byPlayer.put(BOB, List.of(CURRENT));
        return new SpaceSkyService.DiscoveryReport(3, 1, 2, 5, 65_536, byPlayer);
    }

    private static String name(ActorKey key) {
        return key.equals(ALICE) ? "Alice" : "actor#" + key.value();
    }

    @Test
    @DisplayName("the summary names the counts and the shared cap, and lists each player with how many they found")
    void summary() {
        List<String> lines = SpaceDiscoveryReport.discoveries(report(), SpaceDiscoveryReportTest::name,
                Optional.empty());
        assertEquals(List.of(
                "space discoveries: records=3 players=2 noLongerDeclared=1 refusedAtCap=2 durable=5/65536",
                "  Alice (actor#11): 2 discovered", "  actor#12: 1 discovered"), lines);
    }

    @Test
    @DisplayName("one player's list names each object, and a player with none is said to have none")
    void onePlayer() {
        assertEquals(List.of(
                "space discoveries: records=3 players=2 noLongerDeclared=1 refusedAtCap=2 durable=5/65536",
                "  Alice (actor#11) discovered voidcraft:cradle_current",
                "  Alice (actor#11) discovered voidcraft:other_current"),
                SpaceDiscoveryReport.discoveries(report(), SpaceDiscoveryReportTest::name, Optional.of(ALICE)));
        List<String> none = SpaceDiscoveryReport.discoveries(report(), SpaceDiscoveryReportTest::name,
                Optional.of(new ActorKey(99)));
        assertEquals("  actor#99 has discovered nothing", none.get(1));
    }

    @Test
    @DisplayName("a player's name is operator-visible text and is escaped, and so is an object's key")
    void escaped() {
        Map<ActorKey, List<CelestialKey>> byPlayer = new LinkedHashMap<>();
        byPlayer.put(ALICE, List.of(new CelestialKey("voidcraft", "bad\nkey")));
        SpaceSkyService.DiscoveryReport hostile = new SpaceSkyService.DiscoveryReport(1, 0, 0, 1, 10, byPlayer);
        List<String> lines = SpaceDiscoveryReport.discoveries(hostile, key -> "Eve\r\n[ERROR] forged",
                Optional.of(ALICE));
        for (String line : lines) {
            assertTrue(line.chars().noneMatch(c -> c < 0x20 || c == 0x7f), line);
        }
        assertTrue(lines.get(1).contains("bad\\u000akey"), lines.get(1));
    }

    private static VesselRegistry.VesselStatus status(String vessel, boolean declared, Optional<ShipKey> ship,
            Optional<VesselPose> pose) {
        return new VesselRegistry.VesselStatus(new CelestialKey("voidcraft", vessel), declared, ship,
                pose.isPresent(), pose);
    }

    @Test
    @DisplayName("the vessel report says, for each, whether it is declared, bound, and whether the ship resolves")
    void vessels() {
        List<VesselRegistry.VesselStatus> status = List.of(
                status("harness", true, Optional.of(new ShipKey(5)),
                        Optional.of(new VesselPose(new WorldPoint(150_000.5, 128.5, 400.5), 11.3137))),
                status("patrol", true, Optional.of(new ShipKey(6)), Optional.empty()),
                status("free", true, Optional.empty(), Optional.empty()),
                status("old", false, Optional.of(new ShipKey(9)), Optional.empty()));
        assertEquals(List.of(
                "space vessels: declared=3 bound=3 tracked=1 outsideEnvelope=1 nakedEyeRange=20000",
                "  voidcraft:harness declared ship#5 resolves at (150000.5, 128.5, 400.5) extent radius 11.3 m",
                "  voidcraft:patrol declared ship#6 does not resolve: not loaded, destroyed, in another dimension "
                        + "or outside the envelope",
                "  voidcraft:free declared unbound",
                "  voidcraft:old NOT DECLARED ship#9 kept, and tracked again if declared"),
                SpaceDiscoveryReport.vessels(status, 1, 20_000));
    }

    @Test
    @DisplayName("every bind outcome has its own sentence, and a hostile key is escaped")
    void bindReplies() {
        CelestialKey harness = new CelestialKey("voidcraft", "harness");
        ShipKey ship = new ShipKey(5);
        assertEquals("bound voidcraft:harness to ship#5",
                SpaceDiscoveryReport.bind(harness, ship, VesselRegistry.Bind.BOUND, Optional.empty(),
                        Optional.empty()));
        assertEquals("voidcraft:harness is already bound to ship#5",
                SpaceDiscoveryReport.bind(harness, ship, VesselRegistry.Bind.ALREADY_BOUND, Optional.empty(),
                        Optional.empty()));
        assertEquals("refused: no vessel voidcraft:harness is declared; declare it under \"vessels\" in "
                        + "space-content.json and reload",
                SpaceDiscoveryReport.bind(harness, ship, VesselRegistry.Bind.UNDECLARED, Optional.empty(),
                        Optional.empty()));
        assertEquals("refused: voidcraft:harness is bound to ship#7; unbind it first",
                SpaceDiscoveryReport.bind(harness, ship, VesselRegistry.Bind.VESSEL_BOUND_ELSEWHERE,
                        Optional.of(new ShipKey(7)), Optional.empty()));
        assertEquals("refused: ship#5 is already bound to voidcraft:patrol, and a hull is one vessel",
                SpaceDiscoveryReport.bind(harness, ship, VesselRegistry.Bind.SHIP_BOUND_ELSEWHERE, Optional.empty(),
                        Optional.of(new CelestialKey("voidcraft", "patrol"))));
        assertEquals("refused: the durable record cap is full (STATE_CAP); nothing was bound",
                SpaceDiscoveryReport.bind(harness, ship, VesselRegistry.Bind.STATE_CAP, Optional.empty(),
                        Optional.empty()));
        String hostile = SpaceDiscoveryReport.bind(new CelestialKey("voidcraft", "x\ny"), ship,
                VesselRegistry.Bind.UNDECLARED, Optional.empty(), Optional.empty());
        assertTrue(hostile.chars().noneMatch(c -> c < 0x20 || c == 0x7f), hostile);
    }


    @Test
    @DisplayName("a long listing prints the first hundred lines and counts the rest (review minor 7)")
    void listingsAreCapped() {
        Map<ActorKey, List<CelestialKey>> many = new LinkedHashMap<>();
        for (int i = 1; i <= 150; i++) {
            many.put(new ActorKey(i), List.of(CURRENT));
        }
        List<String> lines = SpaceDiscoveryReport.discoveries(new SpaceSkyService.DiscoveryReport(150, 0, 0, 150,
                65_536, many), actor -> "actor#" + actor.value(), Optional.empty());
        assertEquals(1 + 100 + 1, lines.size());
        assertEquals("  ... and 50 more", lines.get(101));
        List<VesselRegistry.VesselStatus> statuses = new java.util.ArrayList<>();
        for (int i = 0; i < 120; i++) {
            statuses.add(new VesselRegistry.VesselStatus(new CelestialKey("voidcraft", "v" + i), true,
                    Optional.empty(), false, Optional.empty()));
        }
        List<String> vessels = SpaceDiscoveryReport.vessels(statuses, 0, 20_000);
        assertEquals(1 + 100 + 1, vessels.size());
        assertEquals("  ... and 20 more", vessels.get(101));
    }

    @Test
    @DisplayName("a command's key is namespace:path, and text with no path is not a key (review minor 1)")
    void keys() {
        assertEquals(Optional.of(new CelestialKey("voidcraft", "harness")),
                SpaceDiscoveryReport.parseKey("voidcraft:harness"));
        assertEquals(Optional.of(new CelestialKey("minecraft", "harness")),
                SpaceDiscoveryReport.parseKey("minecraft:harness"));
        assertEquals(Optional.empty(), SpaceDiscoveryReport.parseKey("voidcraft:"));
        assertEquals(Optional.empty(), SpaceDiscoveryReport.parseKey("harness"));
        assertEquals(Optional.empty(), SpaceDiscoveryReport.parseKey(":harness"));
    }
}
