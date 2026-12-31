package dev.voidcraft.model.sensor;

import java.util.Objects;

/**
 * How loudly a ship is advertising itself, from what it is actually doing.
 *
 * <p>The terms add and then saturate rather than compounding, because a ship that is running hot,
 * fast, shielded, and illuminating is at the top of the scale — there is no "louder than
 * maximum" — and because addition keeps each activity's contribution legible: a crew that shuts
 * down its reactor can read off exactly what that bought them.
 */
public final class EmissionMath {

    private EmissionMath() {
    }

    /**
     * The emission this profile produces.
     *
     * @param profile what the ship is doing
     * @param tuning the configured weights
     * @return emission in permille, 0 to 1000
     */
    public static int emissionPermille(EmissionProfile profile, EmissionTuning tuning) {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(tuning, "tuning");
        long emission = profile.shieldsRaised() ? tuning.shieldsRaisedPermille() : 0L;
        emission += (long) profile.reactorOutputPermille() * tuning.reactorPermille() / 1000L;
        emission += (long) profile.speedPermille() * tuning.speedPermille() / 1000L;
        emission += (long) profile.activeSensorPermille() * tuning.activeSensorPermille() / 1000L;
        emission += (long) profile.polarizedPermille() * tuning.polarizedPermille() / 1000L;
        emission += (long) profile.recentFirePermille() * tuning.recentFirePermille() / 1000L;
        emission += (long) profile.warpFieldPermille() * tuning.warpFieldPermille() / 1000L;
        return (int) Math.min(1000L, emission);
    }
}
