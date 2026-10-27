package dev.voidcraft.model.helm;

/** Stable, per-chair input choices. Every style still requests the same physical Helm capabilities. */
public enum PilotControlStyle {
    MOUSE_HELM(1, "Mouse Helm"),
    DIRECT_MOUSELOOK(2, "Direct Mouselook"),
    DRONE_ASSIST(3, "Drone Assist"),
    KEYBOARD_HELM(4, "Keyboard Helm"),
    AIM_FOLLOW(5, "Aim-and-follow"),
    ACRO_DRIFT(6, "Acro Drift");

    private final int id;
    private final String label;

    PilotControlStyle(int id, String label) {
        this.id = id;
        this.label = label;
    }

    public int id() {
        return id;
    }

    public String label() {
        return label;
    }

    /** Old chairs and unknown settings retain the owner's normal Direct Mouselook choice. */
    public static PilotControlStyle fromId(int id) {
        for (PilotControlStyle style : values()) {
            if (style.id == id) {
                return style;
            }
        }
        return DIRECT_MOUSELOOK;
    }
}
