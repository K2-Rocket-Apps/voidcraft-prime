package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.clean;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** How hard a block pushes and what that does to a hull, against answers worked out by hand. */
class PushRuleTest {

    /**
     * 1,000 kg at 60 m/s is 1.8 MJ, and a plate pushes with 4 MN: it stops after 0.45 of a block, and 0.45 of the
     * block's work is used up.
     */
    @Test
    void oneBlockIsCrushedNoFurtherThanItsMotionPaysFor() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, Small.ONE, BodyKind.HULL, box(PLATE, 1, 1, 1), at(2, 2, -1.3, 60));
        Small.add(region, Small.TWO, BodyKind.FIXED, box(ARMOR, 5, 5, 2), at(0, 0, 0, 0));
        var results = Small.run(region, StepInput.NONE, 60);
        assertEquals(0.45, Small.worn(results, Small.ONE), 0.02);
        assertEquals(0, Small.worn(results, Small.TWO));
        assertEquals(0, Small.speed(region, Small.ONE), 1e-3);
        assertEquals(0.45, region.view().body(Small.ONE).motion().pivot().z() + 1, 0.05);
    }

    /**
     * Nine plates abreast take 36 MJ a layer, and each layer that is gone takes its share of her motion along. Of 162
     * MJ she has 113.4, 68.8 and 28.7 left after one, two and three layers, and that is 0.80 of the fourth, wherever
     * her blocks lie across the wall's.
     */
    @ParameterizedTest
    @CsvSource({"0, 0, 0", "0.5, 0.3, 0", "0, 0, 45", "0.2, 0.7, 20"})
    void aHullIsCrushedLayerByLayer(double x, double y, double turned) {
        BodyMotion motion = new BodyMotion(new WorldPoint(4 + x, 4 + y, -11.3),
                Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(turned)), new WorldVector(0, 0, 60), WorldVector.ZERO);
        CrashRun run = clean(Small.into("a box into a wall, turned by " + turned, box(PLATE, 3, 3, 10), motion,
                BodyKind.FIXED, box(ARMOR, 12, 12, 2), at(0, 0, 0, 0)));
        assertEquals(3.80, run.report().meeting().depth(), 0.1, run.report()::text);
        assertEquals(27, run.report().blocksLost(), run.report()::text);
    }

    /**
     * Four plates abreast, 48 t on each side, 80 m/s: 76.8 MJ. A layer takes 16 MJ and is gone from one side, and the
     * other side has to bring its 4 t to her own speed. So 49.6, 27.0 and 8.8 MJ are left after one, two and three
     * layers, and that is 0.55 of the fourth.
     * Without the thrown blocks it would be 4.8.
     */
    @ParameterizedTest
    @ValueSource(doubles = {0, 40, 1_000})
    void twoHullsGoIntoEachOther(double own) {
        CrashRun run = clean(Small.into("two boxes, the second at " + own, box(PLATE, 2, 2, 12), at(0, 0, -12.3,
                80 - own), BodyKind.HULL, box(PLATE, 2, 2, 12), at(0, 0, 0, -own)));
        assertEquals(3.55, run.report().meeting().depth(), 0.1, run.report()::text);
        assertTrue(run.report().lost().values().stream().allMatch(lost -> lost >= 4), run.report()::text);
    }

    /** Issue 1015: a loose block is no wall. 500 t meet 1 t: she loses 0.12 m/s of her 60, and next to no blocks. */
    @Test
    void aLooseBlockAheadStopsOnlyItself() {
        CrashRun run = clean(Small.into("a hull into a loose block", box(PLATE, 5, 5, 20), at(0, 0, -20.4, 60),
                BodyKind.HULL, box(PLATE, 1, 1, 1), at(2, 2, 0, 0)));
        assertTrue(run.report().lost().get("rammer") <= 1, run.report()::text);
        assertTrue(run.end().body(Small.ONE).motion().velocity().z() > 59.7, run.report()::text);
    }

    /**
     * Two square metres of stone in a hull hold 0.512 MN and two of plate 8 MN, so the stone goes. Dirt in a hull holds
     * less still.
     */
    @ParameterizedTest
    @CsvSource({"minecraft:stone, 0.256", "minecraft:dirt, 0.15"})
    void theWeakerBlockGives(String soft, double work) {
        // 2 t at 10 m/s is 0.1 MJ.
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, Small.ONE, BodyKind.HULL, box(PLATE, 1, 1, 2), at(1, 1, -2.2, 10));
        Small.add(region, Small.TWO, BodyKind.FIXED, box(LabTables.block(soft), 3, 3, 3), at(0, 0, 0, 0));
        var results = Small.run(region, StepInput.NONE, 60);
        assertEquals(0, Small.worn(results, Small.ONE));
        assertEquals(0.1 / work, Small.worn(results, Small.TWO), 0.03);
    }

    /** A landing gear holds 7 MN over 0.11 m; it wears only when it is pushed harder than that. */
    @Test
    void belowTheStaticStrengthATouchLeavesNoWear() {
        EngineRegion region = Small.region(GroundSource.space(), Gravity.DOWN);
        Small.add(region, Small.ONE, BodyKind.HULL, box(PLATE, 3, 10, 3), at(1, 1.0, 1, 0));
        Small.add(region, Small.TWO, BodyKind.FIXED, box(PLATE, 5, 1, 5), at(0, 0, 0, 0));
        var results = Small.run(region, StepInput.NONE, 1200);
        // She presses with 0.1 MN on each square metre, and a plate holds 0.75 MN for ever.
        assertEquals(0, Small.worn(results, Small.ONE) + Small.worn(results, Small.TWO));
        assertEquals(1.0, region.view().body(Small.ONE).motion().pivot().y(), 0.02, "she sank");
    }

    @Test
    void theWeakerShearLimitsSlidingEvenOnTheStrongerFace() {
        EngineRegion region = Small.region(GroundSource.space());
        // The reactive sled crushes first, but the ablative floor only holds 95 kPa
        // sideways. Even with every square metre engaged, the sled loses at most
        // 95 kN / 1000 kg over this step. Grip alone would allow 137.5 kPa.
        Small.add(region, Small.ONE, BodyKind.HULL, box(LabTables.block("voidcraft:reactive_plate"), 3, 1, 3),
                at(2, 1, 2, 10));
        Small.add(region, Small.TWO, BodyKind.FIXED, box(LabTables.block("voidcraft:ablative_plate"), 7, 1, 7),
                at(0, 0, 0, 0));
        region.step(StepInput.of(ForceFrame.of(Small.ONE, 1, new WorldVector(0, -9 * 250_000, 0))));
        double lost = 10 - region.view().body(Small.ONE).motion().velocity().z();
        assertTrue(lost > 1.0 && lost <= 95.0 / 60 + 1e-6, "speed lost " + lost);
    }

    @Test
    void aTurningCornerHitsBeforeTheCentreOfItsFace() {
        EngineRegion region = Small.region(GroundSource.space());
        Rotation turn = Rotation.ofAxisAngle(0, 1, 0, -1.0 / 120);
        WorldVector arm = turn.rotate(new ModelVector(0.5, 0.5, 0.5));
        Small.add(region, Small.ONE, BodyKind.HULL, box(Small.ARMOR, 1, 1, 1),
                new BodyMotion(WorldPoint.ORIGIN.plus(arm.scaled(-1)), turn, WorldVector.ZERO,
                        new WorldVector(0, 1, 0)));
        // The leading edge reaches z = 0.5041 by the end, with no translation at all.
        Small.add(region, Small.TWO, BodyKind.FIXED, box(PLATE, 1, 1, 1), at(-1.3, -0.5, 0.502, 0));
        region.step(StepInput.NONE);
        assertTrue(region.view().body(Small.ONE).motion().spin().y() < 0.999, "the corner felt no push");
    }

    /** Two grips of 0.45 slow a sled by 4.5 m/s in each second: from 5 m/s she slides 2.78 m. */
    @Test
    void aHullSlidingOnAnotherIsSlowedByTheirGrip() {
        EngineRegion region = Small.region(GroundSource.space(), Gravity.DOWN);
        Small.add(region, Small.ONE, BodyKind.HULL, box(PLATE, 3, 1, 3), at(1, 1.0, 1, 5));
        Small.add(region, Small.TWO, BodyKind.FIXED, box(PLATE, 5, 1, 12), at(0, 0, 0, 0));
        var results = Small.run(region, StepInput.NONE, 180);
        assertEquals(2.78, region.view().body(Small.ONE).motion().pivot().z() - 1, 0.1);
        double rubbed = results.stream().flatMap(result -> result.groups().stream())
                .mapToDouble(group -> group.ledger().spent(EnergyLine.RUBBING)).sum();
        assertEquals(0.5 * 9_000 * 25, rubbed, 0.03 * 0.5 * 9_000 * 25);
        assertEquals(0, Small.lost(results, Small.ONE));
    }
}
