package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Barrier;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.shield.ShieldDiscoveryRules;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalMaterialProfile;
import dev.voidcraft.model.collision.MechanicalWork;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.PenetrationMath;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class MechanicalMaterialsTest {
    private static final ShipKey SHIP = new ShipKey(648);
    private static final BlockCell CELL = new BlockCell(1, 2, 3);
    private static final MechanicalWork.Load IMPACT = load(25_000_000);
    private final MaterialCatalog weapons = ProductionMaterialCatalog.create();
    private final DamageState state = new DamageState(DamageRuntimeConfig.defaults());
    private final MechanicalMaterialCatalog catalog = new MechanicalMaterialCatalog(discovery());
    private final MechanicalCellDamage damage = new MechanicalCellDamage(catalog, weapons, state);

    @Test
    void explicitCatalogGoldenIncludesAllBuiltHullGradesAliasesAndFixtures() {
        assertEquals(1, MechanicalMaterialCatalog.VERSION);
        assertRow("hull_plate", 750, 500, 180, 4000, 1600, 4500,
                "hull_plating", "hull_slope", "hull_slope_inverted", "hull_marking", "hull_marking_light");
        assertRow("canopy_glass", 180, 120, 55, 850, 240, 2500, "canopy_slope", "viewport_panel", "viewport");
        assertRow("ablative_plate", 400, 280, 95, 1800, 500, 6000);
        assertRow("belt_armor", 2000, 1500, 500, 20_000, 8000, 5000);
        assertRow("spall_liner", 250, 170, 90, 950, 450, 6000);
        assertRow("structural_rib", 1500, 850, 260, 6500, 2300, 5000, "bulkhead_plating");
        assertRow("reactive_plate", 380, 270, 105, 1700, 550, 5000);
        assertRow("slag", 140, 100, 55, 720, 300, 7000);
        assertRow("interior_trim", 160, 100, 45, 550, 180, 4500, "grate", "catwalk", "wall_panel", "light_strip");
        assertRow("capital_hull_plate", 1800, 1100, 390, 12_000, 4600, 4500);
        assertRow("capital_armor", 9000, 6500, 2300, 80_000, 32_000, 5000);
        assertRow("supercapital_hull_plate", 3000, 2000, 700, 24_000, 9000, 4500);
        assertRow("supercapital_armor", 14_000, 10_000, 3500, 160_000, 64_000, 5000);
        assertRow("strategic_hull_plate", 5000, 3500, 1200, 48_000, 18_000, 4500);
        assertRow("strategic_armor", 22_000, 16_000, 5600, 320_000, 128_000, 5000);
        assertRow("landing_gear", 7000, 4000, 200, 800, 350, 8500);
        assertRow("machinery", 450, 320, 125, 1600, 600, 5000, "command_chair", "command_chair_back", "conn_seat",
                "conn_seat_back", "emergency_cable", "shield_emitter", "shield_emitter_light",
                "shield_emitter_capital", "power_conduit", "bridge_station", "helm_console", "engineering_console",
                "tactical_console", "science_console", "captain_console", "damage_control_console", "viewscreen",
                "viewscreen_console", "operations_console", "computer_station", "automation_console", "defense_console",
                "transporter_console", "hangar_console", "hull_camera");
        assertEquals(profile("shield_emitter"), profile(new Sample(new BlockTypeId("minecraft", "chest"), true, 2, 2)));
    }

    @Test
    void weaponRowsRetainTheirCanonicalBytesAndReactiveSecondary() {
        List<String> paths = List.of("hull_plate", "ablative_plate", "belt_armor", "spall_liner", "structural_rib",
                "capital_hull_plate", "capital_armor", "slag", "canopy_glass", "reactive_plate");
        String expected = """
                voidcraft:hull_plate|12|5|12|72|minecraft:air|0|0
                voidcraft:ablative_plate|4|6|24|48|voidcraft:slag|0|0
                voidcraft:belt_armor|40|12|40|520|minecraft:air|0|0
                voidcraft:spall_liner|6|2|0|12|minecraft:air|0|0
                voidcraft:structural_rib|20|4|8|88|minecraft:air|0|0
                voidcraft:capital_hull_plate|24|8|20|212|minecraft:air|0|0
                voidcraft:capital_armor|96|24|64|2368|voidcraft:slag|0|0
                voidcraft:slag|2|3|4|10|minecraft:air|0|0
                voidcraft:canopy_glass|6|3|6|24|minecraft:air|0|0
                voidcraft:reactive_plate|1|1|32|33|minecraft:air|1|40
                """;
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), weaponRows(paths));
        assertInstanceOf(BlockMutation.RemoveBlock.class, plan("reactive_plate", 1_700_000).mutation().orElseThrow());
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), weaponRows(paths));
        assertEquals(0, state.queuedTotal());
        assertTrue(state.dirtyShips().isEmpty());
    }

    @Test
    void sameLoadBreaksStandardPlateAndCapitalArmorRequiresMorePressureAndWork() {
        var sharedLoad = load(600_000);
        assertTrue(damage.plan(SHIP, CELL, sample("hull_plate"), false, sharedLoad, new Joules(4_000_000))
                .mutation().isPresent());
        var capital = damage.plan(SHIP, CELL, sample("capital_armor"), false, sharedLoad, new Joules(4_000_000));
        assertFalse(capital.yielded());
        assertTrue(capital.integrityChange().isEmpty());
        assertFalse(plan("capital_armor", 4_000_000).integrityChange().orElseThrow().destroyed());
        assertEquals(3 * profile("hull_plate").crushWork().value(), profile("capital_hull_plate").crushWork().value());
        assertEquals(20 * profile("hull_plate").crushWork().value(), profile("capital_armor").crushWork().value());
        assertTrue(profile("landing_gear").staticYieldPa() > profile("hull_plate").staticYieldPa());
        assertTrue(profile("landing_gear").crushWork().value() < profile("hull_plate").crushWork().value());
    }

    @Test
    void repeatImpactAndReducedDefenseWorkUseTheSameDurablePointsAsWeapons() {
        var shielded = plan("hull_plate", 300_000);
        assertTrue(shielded.integrityChange().isEmpty());
        var first = plan("hull_plate", 2_000_000).integrityChange().orElseThrow();
        assertEquals(6, first.after());
        state.applyIntegrity(SHIP, List.of(first));
        var weapon = PenetrationMath.strike(42, weapons.profileOf(first.type()), first.after());
        assertTrue(weapon.destroyed());
        var repeated = plan("hull_plate", 2_000_000).integrityChange().orElseThrow();
        assertTrue(repeated.destroyed());
        // An authored replacement starts pristine even when the original type comes back to the same cell.
        state.replaced(SHIP, CELL);
        assertEquals(first, plan("hull_plate", 2_000_000).integrityChange().orElseThrow());
    }

    @Test
    void layeredHullAndCapitalRemnantSpendWorkOnEveryPhysicalOccupier() {
        assertEquals(new BlockMutation.SetBlock(CELL, id("slag")), plan("ablative_plate", 1_800_000)
                .mutation().orElseThrow());
        assertEquals(new BlockMutation.SetBlock(CELL, id("slag")), plan("capital_armor", 80_000_000)
                .mutation().orElseThrow());
        assertTrue(plan("slag", 719_999).mutation().isEmpty());
        assertInstanceOf(BlockMutation.RemoveBlock.class, plan("slag", 720_000).mutation().orElseThrow());
        assertEquals(Joules.ZERO, fixture(27_470_000, "ablative_plate", "slag", "hull_plate", "belt_armor",
                "spall_liner"));
        assertEquals(Joules.ZERO, fixture(92_720_000, "capital_hull_plate", "capital_armor", "slag"));
    }

    @Test
    void emitterAndConduitHealthAreConsequencesOfBlockWorkAndCarryNoExtraJouleCost() {
        for (String type : List.of("shield_emitter", "power_conduit")) {
            var partial = plan(type, 400_000);
            var change = partial.integrityChange().orElseThrow();
            assertEquals(6, change.after());
            assertEquals(new Joules(400_000), partial.consumed());
            for (int maximum : List.of(60, 100, 250)) {
                var health = new ComponentHealth(maximum, maximum);
                assertEquals(health.withCurrent(maximum - 2), MechanicalCellDamage.occupantAfter(health, change));
                var destroyed = plan(type, 1_600_000).integrityChange().orElseThrow();
                assertEquals(health.withCurrent(0), MechanicalCellDamage.occupantAfter(health, destroyed));
            }
        }
    }

    @Test
    void protectedCellsBlockAndUnknownsAreFiniteWhileNonContactsHaveNoProfile() {
        assertEquals(Barrier.NO_CONTACT, catalog.resolve(Sample.EMPTY, true));
        assertEquals(Barrier.NO_CONTACT, catalog.resolve(sample("breach_field"), false));
        assertEquals(Barrier.NO_CONTACT, catalog.resolve(new Sample(id("wall_panel"), false, 2, 4), false));
        var protectedCell = damage.plan(SHIP, CELL, sample("hull_plate"), true, IMPACT, new Joules(Long.MAX_VALUE));
        assertEquals(Barrier.RIGID, protectedCell.contact());
        assertEquals(new Joules(Long.MAX_VALUE), protectedCell.remaining());
        assertTrue(protectedCell.mutation().isEmpty());
        var unknown = new BlockTypeId("modded", "mystery_plating");
        var malformed = profile(new Sample(unknown, true, Double.NaN, Double.POSITIVE_INFINITY));
        assertEquals("voidcraft:hardness_fallback", malformed.id().toString());
        assertEquals(306_000, malformed.crushWork().value());
        assertEquals(6_300_000, profile(new Sample(unknown, true, Double.MAX_VALUE, Double.MAX_VALUE))
                .crushWork().value());
    }

    private Joules fixture(long budget, String... path) {
        Joules remaining = new Joules(budget);
        for (String occupant : path) {
            var result = damage.plan(SHIP, CELL, sample(occupant), false, IMPACT, remaining);
            assertTrue(result.integrityChange().orElseThrow().destroyed(), occupant);
            remaining = result.remaining();
        }
        return remaining;
    }

    private byte[] weaponRows(List<String> paths) {
        StringBuilder encoded = new StringBuilder();
        for (String path : paths) {
            var row = weapons.profileOf(id(path));
            encoded.append(row.id()).append('|').append(row.integrity()).append('|').append(row.toughness())
                    .append('|').append(row.armorClass()).append('|').append(row.destroyCost()).append('|')
                    .append(row.remnant()).append('|').append(row.secondary().radiusCells()).append('|')
                    .append(row.secondary().energy()).append('\n');
        }
        return encoded.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void assertRow(String name, long staticKpa, long impactKpa, long shearKpa, long crushKj, long shearKj,
            int frictionBasisPoints, String... aliases) {
        var expected = new MechanicalMaterialProfile(new dev.voidcraft.model.damage.MaterialId("voidcraft", name),
                staticKpa * 1000, impactKpa * 1000, shearKpa * 1000, new Joules(crushKj * 1000),
                new Joules(shearKj * 1000), frictionBasisPoints,
                new MechanicalMaterialProfile.DeformationStages(25, 60));
        if (!name.equals("machinery") && !name.equals("interior_trim")) {
            assertEquals(expected, profile(name));
        }
        for (String alias : aliases) {
            assertEquals(expected, profile(alias), alias);
        }
    }

    private MechanicalCellDamage.Prediction plan(String path, long joules) {
        return damage.plan(SHIP, CELL, sample(path), false, IMPACT, new Joules(joules));
    }

    private MechanicalMaterialProfile profile(String path) {
        return profile(sample(path));
    }

    private MechanicalMaterialProfile profile(Sample sample) {
        return assertInstanceOf(Deformable.class, catalog.resolve(sample, false)).profile();
    }

    private static ComponentDiscoveryCatalog discovery() {
        var catalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(catalog);
        ShieldDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static MechanicalWork.Load load(double force) {
        return new MechanicalWork.Load(MechanicalWork.Mode.COMPRESSION, MechanicalWork.Loading.DYNAMIC, force, 1);
    }

    private static Sample sample(String path) {
        return new Sample(id(path), true, 3, 5);
    }

    private static BlockTypeId id(String path) {
        return new BlockTypeId("voidcraft", path);
    }
}
