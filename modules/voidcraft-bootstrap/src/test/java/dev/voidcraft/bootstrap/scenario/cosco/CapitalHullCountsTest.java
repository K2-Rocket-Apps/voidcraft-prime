package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.BlockRegion;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The numbers {@code docs/uss-cosco.md} and {@code docs/uss-tempest.md} quote for each capital hull, held where
 * a build can fail on them (Issue #337): her size, her blocks and sections, her plan's counts and the components
 * production discovery authors from her blocks, by type.
 *
 * <p>A change to a plan that moves one of these is allowed; it has to say so, and update the two documents and
 * this table together. It is what lets a reader reproduce a number in a document with a command.
 */
class CapitalHullCountsTest {

    private record Expected(long blocks, int sections, String size, String plan, String components) {
    }

    private static Expected expected(HullProfile profile) {
        // The Lumen computer fit-out (ADR-0136) moved both: two computer cores and a Computer Station on each bridge
        // (blocks +2, reservations +4), and the grid regrown to feed the cores (Cosco: conduit 35752 to 35795,
        // breakers 146 to 144, blocks 1,180,242 and 3289 reservations before; Tempest: conduit 13959 to 14144,
        // blocks 243,707 and 1735 reservations before).
        return switch (profile) {
            case COSCO -> new Expected(1_180_244L, 1_334, "266 x 156 x 523",
                    "29 decks, 2310 rooms, 30 zones, 11 stairwells, 8 airlocks, 3293 reservations, 15 lift banks",
                    "atmosphere/door=3069, atmosphere/airlock_controller=8, power/conduit=35795, power/breaker=144,"
                            + " power/generator=80, atmosphere/life_support=60, gravity/generator=60,"
                            + " computer/core=2, shield/emitter=42, weapon/beam_mount=4, weapon/phaser_array=268,"
                            + " weapon/spinal_mount=1, tractor/emitter=4, pointdefense/mount=105,"
                            + " launcher/mount=14, launcher/magazine=28, sensor/search_array=3,"
                            + " sensor/survey_array=3, thruster/main_engine=306, thruster/lift_engine=718,"
                            + " thruster/maneuvering=364, viewscreen/hull_camera=7, transit/turbolift=208");
            case TEMPEST -> new Expected(243_709L, 304, "134 x 85 x 259",
                    "15 decks, 401 rooms, 21 zones, 9 stairwells, 8 airlocks, 1739 reservations, 13 lift banks",
                    "atmosphere/door=1081, atmosphere/airlock_controller=8, power/conduit=14144, power/breaker=91,"
                            + " power/generator=80, atmosphere/life_support=42, gravity/generator=41,"
                            + " computer/core=2, shield/emitter=49, weapon/beam_mount=4, weapon/phaser_array=207,"
                            + " weapon/spinal_mount=1, tractor/emitter=4, pointdefense/mount=58,"
                            + " launcher/mount=14, launcher/magazine=28, sensor/search_array=4,"
                            + " sensor/survey_array=3, thruster/main_engine=226, thruster/lift_engine=208,"
                            + " thruster/maneuvering=257, viewscreen/hull_camera=7, transit/turbolift=94");
        };
    }

    private static Map<String, Long> parse(String components) {
        Map<String, Long> byType = new TreeMap<>();
        for (String entry : components.split(",")) {
            String[] parts = entry.trim().split("=");
            byType.put("voidcraft:" + parts[0], Long.parseLong(parts[1]));
        }
        return byType;
    }

    @ParameterizedTest
    @EnumSource(HullProfile.class)
    void herCountsAreTheOnesTheDocumentsQuote(HullProfile profile) {
        Expected want = expected(profile);
        CoscoHull hull = new CoscoHull(profile);
        BlockRegion bounds = hull.bounds();
        assertEquals(want.blocks(), hull.blockCount(), profile + " blocks");
        assertEquals(want.sections(), hull.sections().size(), profile + " sections");
        assertEquals(want.size(), (bounds.max().x() - bounds.min().x() + 1) + " x "
                + (bounds.max().y() - bounds.min().y() + 1) + " x " + (bounds.max().z() - bounds.min().z() + 1),
                profile + " size");
        assertEquals(want.plan(), hull.layout().summary(), profile + " plan");
        Map<String, Long> got = new TreeMap<>();
        hull.componentCounts().forEach((type, n) -> got.put(type.toString(), n));
        assertEquals(parse(want.components()), got, profile + " components by type");
    }
}
