package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import dev.voidcraft.client.warp.WarpViewInput;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * While the Warp camera is open the pilot is only watching ({@link WarpViewInput} decides which key still goes
 * through). Vanilla's key entry points ({@code KeyMappingWarpViewMixin}), the mouse ({@code MouseHandlerSeatMixin})
 * and the fighter's own key polls ({@link FighterFlightInput}) ask here; nothing else needs to, because every other
 * control reads a binding those entry points have kept up.
 */
public final class WarpInputGate {

    private static final WarpViewInput VIEW = new WarpViewInput();

    private WarpInputGate() {
    }

    /** @return whether the view holds the world's input now: it is open, and no screen has taken the keys */
    public static boolean holds() {
        return VIEW.open() && VIEW.holds(Minecraft.getInstance().screen != null);
    }

    /**
     * @param mapping a binding
     * @return whether a press or hold of it is kept from the game now
     */
    public static boolean blocks(KeyMapping mapping) {
        return VIEW.open() && VIEW.blocks(Minecraft.getInstance().screen != null, mapping.getName());
    }

    /**
     * Called by the Warp camera and the tractor movie whenever it opens or closes. Opening lets every held key go, as
     * a screen does, and centres the fighter's stick; closing has the fighter wait for its keys to be let go before it
     * flies on them again.
     *
     * @param open whether the view is open now
     */
    public static void viewChanged(boolean open) {
        switch (VIEW.view(open)) {
            case OPENED -> {
                KeyMapping.releaseAll();
                FighterFlightInput.screenChanged();
            }
            case CLOSED -> FighterFlightInput.screenChanged();
            case NONE -> {
            }
        }
    }
}
