package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.adapter.vs.contact.ContactMaterial.Cell;
import dev.voidcraft.adapter.vs.contact.ContactMaterial.Resistance;
import java.util.List;

/** Seed 659. The surveyed dirt at terrain edit 9873 grew grass before loading. */
final class SoilChange {
    public static void main(String[] args) {
        var soil = new Cell(1, -2166, 111, -2537, "Block{minecraft:dirt}",
                new Resistance(150500, .36644518272425247));
        var turf = new Cell(1, -2166, 111, -2537, "Block{minecraft:grass_block}[snowy=false]",
                new Resistance(160600, .362266500622665));
        var hull = new Cell(0, 0, 0, 0, soil.state(), soil.resistance());
        var trial = new ContactSolver(List.of(hull, soil));
        if (!trial.reviseSoil(turf)) throw new AssertionError("stale price at 9873");
        var face = trial.r[0];
        if (face.q != trial.grid.right[0] || face.q.c != turf || face.q.left != 160600
                || face.q.price != 160600 || ContactSolver.shear(face) != turf.resistance().slip())
            throw new AssertionError("survey and sweep disagree");
        if (trial.reviseSoil(hull)
                || trial.reviseSoil(new Cell(1, soil.x(), soil.y(), soil.z(), soil.state(), soil.resistance(), true))
                || trial.reviseSoil(new Cell(1, soil.x(), soil.y(), soil.z(), "Block{minecraft:stone}", soil.resistance()))
                || trial.reviseSoil(new Cell(1, soil.x(), soil.y(), soil.z()+1, soil.state(), soil.resistance())))
            throw new AssertionError("replaced unsurveyed or protected geometry");
        // At step 60266 of the next flight grass grew over a partly
        // crushed layer. Preserve its work and biased surface in both directions.
        face.q.left -= 60000;
        face.q.size.y = .75;
        face.q.shift.y = -.125;
        if (!trial.reviseSoil(soil) || face.q.left != 90500 || face.q.size.y != .75 || face.q.shift.y != -.125)
            throw new AssertionError("partial softening lost plastic work or geometry");
        if (!trial.reviseSoil(turf) || face.q.left != 100600 || face.q.size.y != .75 || face.q.shift.y != -.125)
            throw new AssertionError("partial hardening lost plastic work or geometry");
        face.q.left = 500;
        if (trial.reviseSoil(soil) || face.q.left != 500 || face.q.c != turf)
            throw new AssertionError("invalidated paid work without a receipt");
        face.q.left = 0;
        if (trial.reviseSoil(soil) || face.q.left != 0) throw new AssertionError("revived failed terrain");
        var locked = new Cell(1, soil.x(), soil.y(), soil.z(), soil.state(), soil.resistance(), true);
        if (new ContactSolver(List.of(locked)).reviseSoil(turf)) throw new AssertionError("bypassed veto");
        System.out.println("terrain quote refresh passed");
    }
}
