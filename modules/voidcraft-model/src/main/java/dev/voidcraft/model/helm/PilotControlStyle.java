package dev.voidcraft.model.helm;

/** Stable, per-chair input choices. Every style still requests the same physical Helm capabilities. */
public enum PilotControlStyle {
    MOUSE_HELM(1, "Mouse Helm"),
    DIRECT_MOUSELOOK(2, "Direct Mouselook"),
    DRONE_ASSIST(3, "Drone Assist"),
    KEYBOARD_HELM(4, "Keyboard Helm"),
    AIM_FOLLOW(5, "Aim-and-follow"),
    ACRO_DRIFT(6, "Acro Drift"),
    SPRING_STICK(7, "Spring Stick"),
    MOUSE_YOKE(8, "Mouse Yoke"),
    BANKED_TURNS(9, "Banked Turns"),
    MOUSE_STRAFE(10, "Mouse Strafe"),
    FLICK_STEPS(11, "Flick Steps"),
    COURSE_CAST(12, "Course Cast");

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
