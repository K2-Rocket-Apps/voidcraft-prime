package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.tactical.holo.ContactTrails;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.ReticleMotion;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import java.util.ArrayList;
import java.util.List;

/**
 * One holotank's own state (ADR-0135 Amendment 3): its camera and where it is easing to, the reticle's motion, the
 * contacts' trails, and what this seat's newest fire results say just happened to the target. The Tactical console
 * keeps one, and so does the standing combat HUD's miniature tank (Issue #505), so the two draw the same tank from
 * the same reports.
 */
final class HoloTank {

    /** The camera: where it is, and where it is easing to. */
    double tankYaw = -0.55;
    double tankPitch = 0.5;
    double tankZoom = 1.0;
    final double[] tankFocus = new double[3];
    double tankYawGoal = -0.55;
    double tankPitchGoal = 0.5;
    double tankZoomGoal = 1.0;
    final double[] tankFocusGoal = new double[3];
    /** 0 free, 1 top, 2 chase, 3 duel. */
    int tankMode;

    final ReticleMotion motion = new ReticleMotion();
    final ContactTrails trails = new ContactTrails();

    /** The waves crossing the target's shell, and when its hull was last struck, a shot fired and a round launched. */
    final List<HoloSolids.Ripple> targetRipples = new ArrayList<>();
    long targetStruckAt = Long.MIN_VALUE / 2;
    long firedAt = Long.MIN_VALUE / 2;
    long launchedAt = Long.MIN_VALUE / 2;
    private long resultSeen = Long.MIN_VALUE;
    private long lastFrameMs = Long.MIN_VALUE;
    private long lastObservedMs = Long.MIN_VALUE;
    /** How long a tank may go undrawn before what arrived meanwhile is history, ms. */
    private static final long AWAY_MS = 1_500;

    /** The camera swings to put a newly designated contact on the far side of the seat's own ship. */
    void swing(TacticalHoloFrame f) {
        if (tankMode != 0 || f.designated == null || !f.designated.positioned()) {
            return;
        }
        double dx = f.designated.positionX() - f.ownX;
        double dy = f.designated.positionY() - f.ownY;
        double dz = f.designated.positionZ() - f.ownZ;
        tankYawGoal = -Math.atan2(dx, dz) + 0.5;
        tankPitchGoal = 0.42;
        tankFocusGoal[0] = dx * 0.28;
        tankFocusGoal[1] = dy * 0.28;
        tankFocusGoal[2] = dz * 0.28;
    }

    /** Eases the camera toward its goal for the camera mode, at the same rate whatever the frame rate. */
    void ease(TacticalHoloFrame f) {
        double seconds = lastFrameMs == Long.MIN_VALUE ? 0.0 : Math.min(0.1, (f.nowMs - lastFrameMs) / 1000.0);
        lastFrameMs = f.nowMs;
        double share = f.config.motionReduced() ? 1.0 : 1.0 - Math.exp(-seconds * 4.5);
        if (tankMode == 1) {
            tankPitchGoal = 1.5;
            tankYawGoal = 0.0;
            java.util.Arrays.fill(tankFocusGoal, 0.0);
        } else if (tankMode == 2) {
            double[] bow = new double[3];
            HoloSolids.apply(f.ownRotation, 0, 0, 1, bow);
            tankPitchGoal = 0.32;
            tankYawGoal = -Math.atan2(bow[0], bow[2]);
            tankFocusGoal[0] = bow[0] * 260;
            tankFocusGoal[1] = 0;
            tankFocusGoal[2] = bow[2] * 260;
        } else if (tankMode == 3 && f.designated != null && f.designated.positioned()) {
            double dx = f.designated.positionX() - f.ownX;
            double dy = f.designated.positionY() - f.ownY;
            double dz = f.designated.positionZ() - f.ownZ;
            tankFocusGoal[0] = dx * 0.5;
            tankFocusGoal[1] = dy * 0.5;
            tankFocusGoal[2] = dz * 0.5;
            tankYawGoal = -Math.atan2(dx, dz) + Math.PI / 2;
            tankPitchGoal = 0.3;
        }
        tankYaw = HoloCam.turnToward(tankYaw, tankYawGoal, share);
        tankPitch += (tankPitchGoal - tankPitch) * share;
        tankZoom += (tankZoomGoal - tankZoom) * share;
        for (int axis = 0; axis < 3; axis++) {
            tankFocus[axis] += (tankFocusGoal[axis] - tankFocus[axis]) * share;
        }
    }

    /**
     * What this seat's newest fire result says just happened: a shot fired, a round launched at the designated
     * contact, a wave across its shell or a flash of its hull. What was answered before the tank was first drawn, or
     * while it went undrawn, is history, not something to replay.
     */
    void observe(TacticalHoloFrame f) {
        targetRipples.removeIf(ripple -> f.nowMs - ripple.atMs() > HoloSolids.Ripple.LIFE_MS);
        // A tank not drawn for a while (the HUD's under an open console, the Science card's while that console was
        // shut) treats whatever arrived meanwhile as history too: only a result it was drawn through is shown.
        boolean away = lastObservedMs == Long.MIN_VALUE || f.nowMs - lastObservedMs > AWAY_MS;
        lastObservedMs = f.nowMs;
        f.latest.ifPresent(result -> {
            if (result.sequence() == resultSeen) {
                return;
            }
            boolean history = resultSeen == Long.MIN_VALUE || away;
            resultSeen = result.sequence();
            if (history) {
                return;
            }
            FireOutcome outcome = result.outcome();
            if (outcome == FireOutcome.FIRED || outcome == FireOutcome.LAUNCHED || outcome == FireOutcome.HIT_SHIELD
                    || outcome == FireOutcome.HIT_HULL || outcome == FireOutcome.MISS) {
                firedAt = f.nowMs;
            }
            if (result.relation() != FireTargetRelation.DESIGNATED) {
                return;
            }
            if (outcome == FireOutcome.LAUNCHED) {
                // Only a launch answered for the designated contact streaks to it.
                launchedAt = f.nowMs;
            }
            if (outcome == FireOutcome.HIT_SHIELD) {
                double[] axis = HoloDefensePage.AXES[result.face().map(Enum::ordinal).orElse(0)];
                targetRipples.add(new HoloSolids.Ripple(axis[0], axis[1], axis[2], f.nowMs, 1.2));
            } else if (outcome == FireOutcome.HIT_HULL) {
                targetStruckAt = f.nowMs;
            }
        });
    }
}
