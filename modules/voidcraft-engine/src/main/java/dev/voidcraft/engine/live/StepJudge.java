package dev.voidcraft.engine.live;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.live.StepRecorder.Frame;
import dev.voidcraft.model.hull.CrashPatch;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.Rotation;
import java.util.EnumSet;
import java.util.Set;

/** Compares the first drawn frame of a step to the authoritative sample, in the same region. */
public final class StepJudge {

    public enum Fault {
        STEP, SHIP, GROUP, POSE, CHANGES, EFFECT_TIME, PATCHES
    }

    private StepJudge() {
    }

    public static Set<Fault> compare(Frame solved, Frame drawn) {
        var faults = EnumSet.noneOf(Fault.class);
        if (solved.step() != drawn.step()) {
            faults.add(Fault.STEP);
        }
        if (!solved.groupOf().equals(drawn.groupOf())) {
            faults.add(Fault.GROUP);
        }
        if (!solved.poses().keySet().equals(drawn.poses().keySet())) {
            faults.add(Fault.SHIP);
        }
        solved.poses().forEach((ship, pose) -> {
            BodyMotion actual = drawn.poses().get(ship);
            if (actual != null && (pose.pivot().distanceTo(actual.pivot()) > 0.01
                    || beyondTurnLimit(pose.rotation(), actual.rotation()))) {
                faults.add(Fault.POSE);
            }
        });
        if (!solved.changes().equals(drawn.changes())) {
            faults.add(Fault.CHANGES);
        }
        if (!solved.effects().keySet().equals(drawn.effects().keySet())) {
            faults.add(Fault.PATCHES);
        }
        drawn.effects().forEach((ship, group) -> effects(faults, ship, group, solved));
        return Set.copyOf(faults);
    }

    private static void effects(Set<Fault> faults, ShipId id, CrashPatch.Group drawn, Frame solved) {
        if (drawn.step() != solved.step()) {
            faults.add(Fault.EFFECT_TIME);
        }
        CrashPatch.Group expected = solved.effects().get(id);
        if (!drawn.equals(expected)) {
            faults.add(Fault.PATCHES);
        }
        if (expected != null && drawn.patches().size() == expected.patches().size()) {
            for (int i = 0; i < drawn.patches().size(); i++) {
                var a = drawn.patches().get(i);
                var b = expected.patches().get(i);
                if (!a.shipA().equals(b.shipA()) || !a.shipB().equals(b.shipB())) {
                    faults.add(Fault.SHIP);
                }
            }
        }
    }

    private static final double TURN_LIMIT = Math.cos(Math.toRadians(0.05) / 2);

    private static boolean beyondTurnLimit(Rotation a, Rotation b) {
        return Math.abs(dot(a, b)) < TURN_LIMIT * Math.sqrt(dot(a, a) * dot(b, b));
    }

    private static double dot(Rotation a, Rotation b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w();
    }
}
