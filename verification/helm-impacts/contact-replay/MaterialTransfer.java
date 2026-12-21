package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.List;

/** Test the work and slip actually used by the same cell path as the flight rig. */
final class MaterialTransfer {
    private static void check(String id, long crush, long shear, double friction) {
        var block = ReplayMaterials.recorded(1, 0, 0, 0, "Block{voidcraft:" + id + "}[facing=north]");
        var face = new ContactSolver(List.of(block)).r[0];
        Replay.check(face.q.price, crush, 0);
        Replay.check(ContactSolver.shear(face), Math.min(friction, (double) shear / crush), 1e-14);
        face.left = face.q.left;
        var pose = new ContactSolver.Pose();
        pose.start[0] = pose.end[0] = new org.joml.Vector3d(1, 0, 0);
        double work = face.trim(0, pose.end[0], pose, 1, 1);
        Replay.check(work, crush, 1e-7);
    }

    private static void rejectEmpty(String state) {
        try {
            ReplayMaterials.recorded(1, 0, 0, 0, state);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("assigned crush work to " + state);
    }

    private static void singleEvaluation() {
        var rock = ReplayMaterials.recorded(1, 0, 0, 0, "Block{minecraft:stone}");
        var original = new ContactSolver(List.of(rock)).r[0];
        var face = new ContactSolver.TrialCell(original.q) {
            int evaluations;

            @Override
            double ramp(double width) {
                evaluations++;
                return super.ramp(width);
            }
        };
        face.size.set(1, 1, 1);
        face.left = face.q.price;
        var pose = new ContactSolver.Pose();
        pose.start[0] = pose.end[0] = new org.joml.Vector3d(1, 0, 0);
        for (double d : new double[]{.00005, .1, .03}) {
            face.evaluations = 0;
            if (!(face.slope(0, 1) > 0 && face.trim(0, pose.end[0], pose, d, 1) > 0))
                throw new AssertionError("unloaded face");
            if (face.evaluations > 2) throw new AssertionError("redundant ramp " + face.evaluations);
        }
    }

    public static void main(String[] args) {
        singleEvaluation();
        // A vanishing-slip patch cannot pay for its own geometric stroke
        // by renormalizing its vanishing reaction back to infinity.
        if (Double.isFinite(ContactSolver.manifoldScale(60, 1e-25, false)))
            throw new AssertionError("unbacked shear work");
        Replay.check(ContactSolver.manifoldScale(60, 40, true), 1.5, 0);
        // In auto58, the first excavated grass block carried snowy=false.
        // Changing a state flag must not replace soil inertia with snow.
        for (String suffix : new String[]{"", "[snowy=false]", "[snowy=true]"}) {
            Replay.check(ContactSolver.density("Block{minecraft:grass_block}" + suffix), 1600, 0);
            Replay.check(ContactSolver.density("Block{minecraft:stone}" + suffix), 2700, 0);
        }
        Replay.check(ContactSolver.density("Block{minecraft:snow_block}"), 100, 0);
        Replay.check(ContactSolver.density("Block{minecraft:oak_leaves}[distance=2]"), 10, 0);
        Replay.check(ContactSolver.density("Block{minecraft:packed_ice}"), 950, 0);
        Replay.check(ContactSolver.density("Block{example:device}"), 2700, 0);
        Replay.check(ContactSolver.density("Block{example:snow_machine}"), 2700, 0);
        // At first failure a second, stronger layer can still be below its reload
        // knee. Check both inverses against the integral's piecewise derivative.
        for (double travel : new double[]{0, .0001, .002, .01, .99, 1}) {
            double force = 3000 * travel + 200 * Math.min(1, travel / .002);
            Replay.check(ContactSolver.strokeAt(force, 3000, 200, .002, 1), travel, 1e-12);
        }
        // An excavated layer can break while the opposing surface is
        // still compressing. Check both directions, including a reload
        // below yield. The swept mass moves through b / (a + b).
        for (double travel : new double[]{.00001, .002, .07, .5, .9999}) {
            double strength = 3000 * travel + 200 * Math.min(1, travel / .002);
            double fraction = travel / (.25 + travel);
            double hull = strength + 20000 * fraction * fraction;
            Replay.check(ContactSolver.mateStroke(hull, 3000, 200, .002, 1, .25, 20000, true),
                    travel, 1e-11);
            double rock = strength - .2 * (1 - fraction) * (1 - fraction);
            Replay.check(ContactSolver.mateStroke(rock, 3000, 200, .002, 1, .25, .2, false),
                    travel, 1e-11);
        }
        // At the same rock failure load, a faster impact compresses the hull further.
        double slow = ContactSolver.mateStroke(256000, 40000000, 0, .002, 1, 1, 270000, false);
        double fast = ContactSolver.mateStroke(256000, 40000000, 0, .002, 1, 1, 27000000, false);
        if (!(0 < slow && slow < fast && fast < 1)) throw new AssertionError("lost surviving stroke");
        // Same fallback type at different positions can have different hardness.
        var mineral = new BlockTypeId("minecraft", "andesite");
        var soft = new Sample(mineral, true, 1.5, 6);
        var hard = new Sample(mineral, true, 3, 6);
        var a = ContactMaterial.Resistance.sampled(soft, false);
        var b = ContactMaterial.Resistance.sampled(hard, false);
        Replay.check(a.crush(), 256000, 0);
        Replay.check(a.slip(), 86800. / 256000, 1e-14);
        Replay.check(b.crush(), 406000, 0);
        for (var blocked : List.of(Sample.EMPTY, new Sample(mineral, true, -1, 6), soft)) {
            try {
                ContactMaterial.Resistance.sampled(blocked, blocked == soft);
                throw new AssertionError("non-deformable sample entered survey");
            } catch (IllegalArgumentException expected) {
                // A rigid contact needs a separate boundary in the solver.
            }
        }
        rejectEmpty("Block{minecraft:air}");
        rejectEmpty("Block{voidcraft:breach_field}");
        check("belt_armor", 20_000_000, 8_000_000, .5);
        check("capital_armor", 80_000_000, 32_000_000, .5);
        check("strategic_armor", 320_000_000, 128_000_000, .5);
        check("strategic_hull_plate", 48_000_000, 18_000_000, .45);
        check("hull_slope", 4_000_000, 1_600_000, .45);
        check("spall_liner", 950_000, 450_000, .6);
        check("wall_panel", 550_000, 180_000, .45);
        check("landing_gear", 800_000, 350_000, .85);
        check("viewport", 850_000, 240_000, .25);
    }
}
