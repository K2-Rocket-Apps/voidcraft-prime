package dev.voidcraft.client.helm;

/** Local camera selection; a failed exterior pose must retain the chair's HUD. */
public final class SeatCameraState {
    public enum Mode {
        CHAIR, CHASE, EXTERIOR_FPV
    }

    private Mode requested = Mode.CHAIR;
    private Mode resolved = Mode.CHAIR;

    public void toggleFpv() {
        requested = requested == Mode.EXTERIOR_FPV ? Mode.CHAIR : Mode.EXTERIOR_FPV;
    }

    public void toggleChase() {
        requested = requested == Mode.CHASE ? Mode.CHAIR : Mode.CHASE;
    }

    public void resolve(boolean available) {
        resolved = available ? requested : Mode.CHAIR;
    }

    public void reset() {
        requested = Mode.CHAIR;
        resolved = Mode.CHAIR;
    }

    public Mode requested() {
        return requested;
    }

    public Mode resolved() {
        return resolved;
    }

    public boolean hologramHud() {
        return resolved != Mode.CHASE;
    }
}
