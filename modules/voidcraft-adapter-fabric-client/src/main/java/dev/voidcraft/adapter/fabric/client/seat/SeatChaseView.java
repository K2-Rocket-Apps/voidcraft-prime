package dev.voidcraft.adapter.fabric.client.seat;

import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import dev.voidcraft.client.helm.ChaseCamera;
import java.util.Optional;
import net.minecraft.client.Minecraft;

/**
 * A seated pilot's chase view (ADR-0128 Amendment 2, plan §6.3): the Helm flight view's key (V by default) puts the
 * camera behind and above the ship, as the Helm's flight view does, and a second press brings it back to the seat.
 *
 * <p>It is the camera and nothing else. The pilot stays seated, flies with the same keys and mouse, and every command
 * still goes through the seat channel. The seat's screen HUD gives way to the rig standing round the chair, as in
 * third person, and the conformal marks are drawn from this camera's own pose. Standing up turns it off, so the next
 * sit starts in the seat.
 *
 * <p>Valkyrien Skies mounts the camera of a player riding anything in a shipyard after the camera's own setup, so the
 * pose is put back after that (the {@code GameRendererSeatChaseMixin}).
 */
public final class SeatChaseView {

    private static boolean on;

    private SeatChaseView() {
    }

    /** Turns the view on or off; the seat's input reads the key. */
    static void toggle() {
        on = !on;
    }

    /** Back to the seat's own camera: on standing up, and at each connection boundary. */
    static void reset() {
        on = false;
    }

    /**
     * Whether the pilot asked for the chase view and is seated. The camera is the chase camera only when
     * {@link #camera} has a pose as well; what the screen draws follows {@code HelmFlightView.chasing}, this frame's
     * camera, not this.
     *
     * @return whether it is asked for
     */
    public static boolean on() {
        return on && SeatClientState.seated();
    }

    /**
     * The chase camera's pose this frame, when the view is on.
     *
     * @return the pose, empty when the view is off or the ship is not rendered
     */
    public static Optional<ChaseCamera.Pose> camera() {
        if (!on()) {
            return Optional.empty();
        }
        return HelmFlightView.chaseOfShipCarrying(Minecraft.getInstance());
    }
}
