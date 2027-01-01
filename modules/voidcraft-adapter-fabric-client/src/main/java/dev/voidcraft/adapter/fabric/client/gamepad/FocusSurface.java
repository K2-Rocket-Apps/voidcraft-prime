package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.client.gamepad.Focus;
import java.util.List;

/** Non-widget controls supply the same bounds they use for pointer hit testing. */
public interface FocusSurface {
    void controls(List<Focus> targets);

    default Focus hologram() {
        return null;
    }
}
