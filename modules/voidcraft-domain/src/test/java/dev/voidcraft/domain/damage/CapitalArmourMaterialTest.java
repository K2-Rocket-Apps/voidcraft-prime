package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.CellStrike;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.PenetrationMath;
import dev.voidcraft.model.projectile.WarheadSpec;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271's capital armour, checked against the actual strike arithmetic with every weapon's
 * energy read from its shipped tuning. The numbers in {@code ProductionMaterialCatalog}'s account
 * of capital armour are this test's.
 */
class CapitalArmourMaterialTest {

    private static final BlockTypeId CAPITAL_ARMOR = id("capital_armor");
    private static final BlockTypeId CAPITAL_HULL_PLATE = id("capital_hull_plate");
    private static final BlockTypeId BELT_ARMOR = id("belt_armor");
    private static final BlockTypeId HULL_PLATE = id("hull_plate");
    private static final BlockTypeId SLAG = id("slag");

    private static final int LIGHT_BEAM = WeaponTuning.lightBeam().shotEnergyCost();
    private static final int BEAM = WeaponTuning.beamDefaults().shotEnergyCost();
    private static final int CAPITAL_BEAM = WeaponTuning.capitalBeam().shotEnergyCost();
    private static final int SPINAL = WeaponTuning.spinalDefaults().shotEnergyCost();
    private static final int MISSILE = WarheadSpec.missileDefaults().energy();
    private static final int TORPEDO = WarheadSpec.torpedoDefaults().energy();
    private static final int HEAVY_TORPEDO = WarheadSpec.heavyTorpedoDefaults().energy();

    @Test
    @DisplayName("capital armour, capital hull plate and both hull markings have their exact profiles")
    void exactProfiles() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        MaterialProfile armour = catalog.profileOf(CAPITAL_ARMOR);
        assertEquals("voidcraft:capital_armor", armour.id().toString());
        assertEquals(List.of(96, 24, 64), List.of(armour.integrity(), armour.toughness(), armour.armorClass()));
        assertEquals(SLAG, armour.remnant(), "a defeated capital plate leaves slag, like an ablative plate");
        assertEquals(2_368, armour.destroyCost());
        assertFalse(armour.secondary().detonates());

        MaterialProfile skin = catalog.profileOf(CAPITAL_HULL_PLATE);
        assertEquals("voidcraft:capital_hull_plate", skin.id().toString());
        assertEquals(List.of(24, 8, 20), List.of(skin.integrity(), skin.toughness(), skin.armorClass()));
        assertEquals(BlockTypeId.AIR, skin.remnant());
        assertEquals(212, skin.destroyCost());

        MaterialProfile hull = catalog.profileOf(HULL_PLATE);
        assertSame(hull, catalog.profileOf(id("hull_marking")), "a marking is hull plate, painted");
        assertSame(hull, catalog.profileOf(id("hull_marking_light")));
        assertEquals(72, hull.destroyCost());
    }

    @Test
    @DisplayName("no turret and no standard torpedo cuts a fresh capital armour cell in one hit")
    void capitalArmourAgainstEveryShippedWeapon() {
        MaterialProfile armour = ProductionMaterialCatalog.create().profileOf(CAPITAL_ARMOR);
        assertEquals(List.of(150, 250, 625, 800, 2_000, 3_200, 4_000),
                List.of(LIGHT_BEAM, BEAM, CAPITAL_BEAM, MISSILE, TORPEDO, HEAVY_TORPEDO, SPINAL),
                "the energies the worked numbers below are for");

        assertEquals(new CellStrike(LIGHT_BEAM, 64, 72, 3, 0, 14, false), PenetrationMath.strike(LIGHT_BEAM, armour));
        assertEquals(new CellStrike(BEAM, 64, 168, 7, 0, 18, false), PenetrationMath.strike(BEAM, armour));
        assertEquals(new CellStrike(CAPITAL_BEAM, 64, 552, 23, 0, 9, false),
                PenetrationMath.strike(CAPITAL_BEAM, armour));
        assertEquals(new CellStrike(MISSILE, 64, 720, 30, 0, 16, false), PenetrationMath.strike(MISSILE, armour));
        assertEquals(new CellStrike(TORPEDO, 64, 1_920, 80, 0, 16, false), PenetrationMath.strike(TORPEDO, armour),
                "a standard torpedo leaves 16 of 96 integrity standing");
        assertEquals(new CellStrike(HEAVY_TORPEDO, 64, 2_304, 96, 832, 0, true),
                PenetrationMath.strike(HEAVY_TORPEDO, armour), "the heavy torpedo is what opens a capital belt");
        assertEquals(new CellStrike(SPINAL, 64, 2_304, 96, 1_632, 0, true), PenetrationMath.strike(SPINAL, armour));
    }

    @Test
    @DisplayName("a capital hull plate is cut by one standard beam shot but not by a light one")
    void capitalHullPlateAgainstBeams() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        MaterialProfile skin = catalog.profileOf(CAPITAL_HULL_PLATE);
        assertEquals(new CellStrike(BEAM, 20, 192, 24, 38, 0, true), PenetrationMath.strike(BEAM, skin));
        assertEquals(new CellStrike(LIGHT_BEAM, 20, 128, 16, 0, 2, false), PenetrationMath.strike(LIGHT_BEAM, skin),
                "a light turret needs two shots at the same cell");
        // Against the standard hull plate the same light shot goes through with energy left over.
        assertTrue(PenetrationMath.strike(LIGHT_BEAM, catalog.profileOf(HULL_PLATE)).destroyed());
    }

    @Test
    @DisplayName("under sustained standard beam fire a capital armour cell lasts 14 shots to belt armour's 3")
    void sustainedFireAgainstOneCell() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        assertEquals(3, shotsToDefeat(catalog.profileOf(BELT_ARMOR), BEAM));
        assertEquals(14, shotsToDefeat(catalog.profileOf(CAPITAL_ARMOR), BEAM));
        assertEquals(5, shotsToDefeat(catalog.profileOf(CAPITAL_ARMOR), CAPITAL_BEAM));
        assertEquals(2, shotsToDefeat(catalog.profileOf(CAPITAL_ARMOR), TORPEDO));
        assertEquals(1, shotsToDefeat(catalog.profileOf(CAPITAL_ARMOR), HEAVY_TORPEDO));
    }

    @Test
    @DisplayName("a defeated capital plate leaves slag, and the slag must still be cleared")
    void defeatedCapitalArmourLeavesSlag() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        MaterialProfile armour = catalog.profileOf(CAPITAL_ARMOR);
        CellStrike defeat = PenetrationMath.strike(HEAVY_TORPEDO, armour);
        assertTrue(defeat.destroyed());
        MaterialProfile remnant = catalog.profileOf(armour.remnant());
        assertEquals("voidcraft:slag", remnant.id().toString());
        CellStrike clear = PenetrationMath.strike(defeat.leftover(), remnant);
        assertTrue(clear.destroyed());
        assertEquals(defeat.leftover() - remnant.destroyCost(), clear.leftover());
        assertEquals(BlockTypeId.AIR, remnant.remnant());
    }

    @Test
    @DisplayName("every new material bounces at its armour class and conserves energy")
    void boundariesAndConservation() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        Random random = new Random(271L);
        for (String name : List.of("capital_armor", "capital_hull_plate", "hull_marking", "hull_marking_light")) {
            MaterialProfile profile = catalog.profileOf(id(name));
            CellStrike bounce = PenetrationMath.strike(profile.armorClass(), profile);
            assertEquals(0, bounce.integrityRemoved(), name);
            assertEquals(0, bounce.leftover(), name);
            assertFalse(PenetrationMath.strike(profile.destroyCost() - 1, profile).destroyed(), name);
            assertTrue(PenetrationMath.strike(profile.destroyCost(), profile).destroyed(), name);
            for (int i = 0; i < 1000; i++) {
                int energy = random.nextInt(MaterialProfile.MAX_ENERGY + 1);
                CellStrike strike = PenetrationMath.strike(energy, profile);
                assertEquals(energy, strike.armorSpent() + strike.toughnessSpent() + strike.leftover()
                        + strike.stopped(), name);
            }
        }
    }

    private static int shotsToDefeat(MaterialProfile profile, int energy) {
        int remaining = profile.integrity();
        for (int shot = 1; shot <= 1_000; shot++) {
            CellStrike strike = PenetrationMath.strike(energy, profile, remaining);
            if (strike.destroyed()) {
                return shot;
            }
            remaining -= strike.integrityRemoved();
        }
        throw new AssertionError("never defeated");
    }

    private static BlockTypeId id(String path) {
        return new BlockTypeId("voidcraft", path);
    }
}
