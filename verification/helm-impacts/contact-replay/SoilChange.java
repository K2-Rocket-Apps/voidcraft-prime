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
        face.q.left -= 1000;
        if (trial.reviseSoil(soil) || face.q.left != 159600) throw new AssertionError("reset partial work");
        face.q.left = 0;
        if (trial.reviseSoil(soil) || face.q.left != 0) throw new AssertionError("revived failed terrain");
        var locked = new Cell(1, soil.x(), soil.y(), soil.z(), soil.state(), soil.resistance(), true);
        if (new ContactSolver(List.of(locked)).reviseSoil(turf)) throw new AssertionError("bypassed veto");
        System.out.println("terrain quote refresh passed");
    }
}
