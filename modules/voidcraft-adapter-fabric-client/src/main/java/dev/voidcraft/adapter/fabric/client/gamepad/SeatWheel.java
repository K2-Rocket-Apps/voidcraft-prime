package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.client.gamepad.Pad.Action.*;

import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.client.gamepad.Pad.Sample;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** Hold View and point, or open Orders and confirm. The seat consumes the choice exactly once. */
public final class SeatWheel {
    public enum Choice {
        NEXT_TARGET, RETICLE, RELEASE_TARGET, FIRE_GROUP, ENGINE, WEAPONS, SHIELD_POWER, BALANCE,
        PURSUE, SCAN, POINT_DEFENCE, LOWER_SHIELDS, STAND, CONTROLS, HOLD_FIRE, ENGAGE
    }

    private boolean held;
    private boolean cancelled;
    private boolean orders;
    private int selection = -1;
    private Choice pending;

    public boolean open() {
        return held || orders;
    }

    boolean cancelled() {
        return cancelled;
    }

    /** The seat owns the throttle lever and applies the same steps as the keyboard. */
    public int leverStep() {
        return Gamepad.pressed(LIFT) ? 100 : Gamepad.pressed(DESCEND) ? -100 : 0;
    }

    public Choice take() {
        Choice result = pending;
        pending = null;
        return result;
    }

    void reset() {
        cancelled = false;
        held = false;
        orders = false;
        selection = -1;
        pending = null;
    }

    void commands() {
        orders = true;
        selection = -1;
    }

    boolean tick(Sample sample) {
        pending = null;
        cancelled &= Gamepad.held(STOP);
        if (!open() && !Gamepad.pressed(WHEEL)) {
            return false;
        }
        if (Gamepad.pressed(STOP)) {
            reset();
            cancelled = true;
            return true;
        }
        held = !orders && Gamepad.held(WHEEL);
        if (Math.hypot(sample.lx(), sample.ly()) > .5) {
            int sector = (int) Math.round(Math.atan2(sample.lx(), -sample.ly()) * 4 / Math.PI);
            selection = Math.floorMod(sector, 8);
        }
        if (orders ? Gamepad.pressed(FIRE) : !held) {
            if (selection >= 0) {
                pending = Choice.values()[selection + (orders ? 8 : 0)];
                if (pending == Choice.CONTROLS) {
                    Minecraft.getInstance().setScreen(new Settings(null));
                }
            }
            orders = false;
            selection = -1;
        }
        return true;
    }

    void draw(GuiGraphics graphics, Minecraft client) {
        if (!SeatClientState.seated()) {
            return;
        }
        if (!open()) {
            String hint = Gamepad.hint(WHEEL, "") + "  Hold for wheel    " + Gamepad.hint(COMMANDS, "")
                    + "  Orders / stand    " + Gamepad.hint(STOP, "") + "  Stop";
            graphics.drawCenteredString(client.font, hint, graphics.guiWidth() / 2, graphics.guiHeight() - 12,
                    0xffb1e9ff);
            return;
        }
        int x = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() / 2;
        int r = Math.min(80, y - 20);
        graphics.fill(x - r - 55, y - r - 14, x + r + 55, y + r + 14, 0xdf041225);
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4;
            String label = Choice.values()[i + (orders ? 8 : 0)].name().replace('_', ' ');
            graphics.drawCenteredString(client.font, label, x + (int) ((r + 12) * Math.sin(angle)),
                    y - 4 - (int) (r * Math.cos(angle)), selection == i ? 0xffffc853 : 0xffa4f4ff);
        }
        graphics.drawCenteredString(client.font, orders ? Gamepad.hint(FIRE, "") + " Confirm" : "Release",
                x, y - 6, 0xffffffff);
        graphics.drawCenteredString(client.font, Gamepad.hint(STOP, "") + " Cancel", x, y + 6, 0xff95cded);
        String lever = Gamepad.hint(DESCEND, "") + " -  Throttle  + " + Gamepad.hint(LIFT, "");
        graphics.drawCenteredString(client.font, lever, x, y + 20, 0xff95cded);
    }
}
