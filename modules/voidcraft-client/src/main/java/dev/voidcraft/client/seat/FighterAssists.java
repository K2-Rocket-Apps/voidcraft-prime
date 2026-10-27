package dev.voidcraft.client.seat;

import dev.voidcraft.model.helm.PilotControlStyle;

/** One chair session's assist choices, distinct from the player's saved normal-flight preference. */
public final class FighterAssists {
    private final boolean persistent;
    private boolean stabilization;
    private boolean damping;

    public FighterAssists(PilotControlStyle style, boolean comparison, FighterPreferences saved) {
        persistent = style == PilotControlStyle.DIRECT_MOUSELOOK && !comparison;
        stabilization = style == PilotControlStyle.DIRECT_MOUSELOOK ? saved.stabilization()
                : style != PilotControlStyle.ACRO_DRIFT;
        damping = style == PilotControlStyle.DIRECT_MOUSELOOK ? saved.velocityDamping()
                : style != PilotControlStyle.ACRO_DRIFT;
    }

    public boolean stabilization() {
        return stabilization;
    }

    public boolean damping() {
        return damping;
    }

    /** Returns the saved preference unchanged for a comparison chair. */
    public FighterPreferences toggleStabilization(FighterPreferences saved) {
        stabilization = !stabilization;
        return persistent ? new FighterPreferences(saved.sensitivity(), stabilization, saved.velocityDamping()) : saved;
    }

    /** Returns the saved preference unchanged for a comparison chair. */
    public FighterPreferences toggleDamping(FighterPreferences saved) {
        damping = !damping;
        return persistent ? new FighterPreferences(saved.sensitivity(), saved.stabilization(), damping) : saved;
    }
}
