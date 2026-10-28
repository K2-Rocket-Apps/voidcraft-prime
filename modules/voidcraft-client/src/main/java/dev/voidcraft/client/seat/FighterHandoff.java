package dev.voidcraft.client.seat;

/** A computer order owns flight until fresh physical input; generated steering is never a takeover. */
public final class FighterHandoff {
    private boolean yielded;
    private boolean autopilot;
    private int heldKeys;

    /** Called before sending a local flight order, covering the delay before server status arrives. */
    public void computerOrder(int keys) {
        yielded = true;
        heldKeys = keys;
    }

    /** Keys are a bit mask of physical flight buttons; mouseMoved means a new relative event, not a cached axis. */
    public boolean manual(boolean automatic, int keys, boolean mouseMoved) {
        if (automatic && !autopilot) {
            yielded = true;
        }
        autopilot = automatic;
        boolean freshKey = (keys & ~heldKeys) != 0;
        heldKeys = keys;
        if (freshKey || mouseMoved) {
            yielded = false;
        }
        return !yielded;
    }

    public void reset() {
        yielded = false;
        autopilot = false;
        heldKeys = 0;
    }

    /** Match the existing tools which replace HELM_SET_INTENT or NAV_SET_AUTOPILOT, not throttle/power. */
    public static boolean replacesFlight(String tool) {
        return tool.equals("autopilot_order") || tool.equals("helm_all_stop") || tool.equals("helm_emergency_stop");
    }
}
