package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.client.gamepad.Pad.Action.*;

import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.seat.HoldTimer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** Hold View and point, or open Orders and confirm. The seat consumes the choice exactly once. */
public final class SeatWheel {
    public enum Choice {
        NEXT_TARGET, RETICLE, RELEASE_TARGET, FIRE_GROUP, ENGINE, WEAPONS, SHIELD_POWER, BALANCE,
        PURSUE, SCAN, POINT_DEFENCE, LOWER_SHIELDS, STAND, CONTROLS, HOLD_FIRE, ENGAGE,
        FLIGHT, COMBAT, POWER, SENSORS, SYSTEMS, EXTERIOR("exterior_fpv"), ANGLE("camera_angle"), PILOT_MODE,
        HELM("claim_helm"), TACTICAL("claim_tactical"), ENGINEERING("claim_engineering"), SCIENCE("claim_science"),
        RETURN_ALL("claim_return"), STABILIZATION, DAMPING, RECENTER,
        FORWARD("shield_forward"), DORSAL("shield_dorsal"), STARBOARD("shield_starboard"), VENTRAL("shield_ventral"),
        AFT("shield_aft"), ZOOM_OUT, PORT("shield_port"), ZOOM_IN;

        private final String seatKey;

        Choice() {
            this(null);
        }

        Choice(String seatKey) {
            this.seatKey = seatKey;
        }

        public String seatKey() {
            return seatKey;
        }
    }

    private static final String[] PAGES = {"Quick", "Orders", "Panels", "Crew", "Shield focus"};
    private static final Choice[] ITEMS = Choice.values();

    private final HoldTimer handoff = new HoldTimer(SeatInput.RELEASE_TICKS);
    private boolean held;
    private boolean cancelled;
    private int page;
    private int selection = -1;
    private Choice pending;

    public boolean open() {
        return held || page != 0;
    }

    private boolean ordersOpen() {
        return page != 0;
    }

    /** Keep partial holds local to Orders. Cancellation or a device change cannot become a tap to take control. */
    public boolean release(boolean down) {
        return handoff.tick(ordersOpen() && down);
    }

    public boolean takeTapped() {
        return ordersOpen() && handoff.tapped();
    }

    public double releaseProgress() {
        return handoff.progress();
    }

    /** Flight preferences are read before the seat consumes its command for the tick. */
    public boolean chose(Choice choice) {
        return pending == choice;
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
        handoff.tick(false);
        cancelled = false;
        held = false;
        page = 0;
        selection = -1;
        pending = null;
    }

    void commands() {
        page = page % (PAGES.length - 1) + 1;
        selection = -1;
    }

    void point(double x, double y) {
        if (Math.hypot(x, y) > .5) {
            int sector = (int) Math.round(Math.atan2(x, -y) * 4 / Math.PI);
            selection = Math.floorMod(sector, 8);
        }
    }

    Choice selected() {
        return selection < 0 ? null : ITEMS[page * 8 + selection];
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
        if (ordersOpen() && Gamepad.pressed(COMMANDS)) {
            commands();
            return true;
        }
        held = !ordersOpen() && Gamepad.held(WHEEL);
        point(sample.lx(), sample.ly());
        if (ordersOpen() ? Gamepad.pressed(FIRE) : !held) {
            pending = selected();
            if (pending == Choice.CONTROLS) {
                Minecraft.getInstance().setScreen(new Settings(null));
            }
            page = 0;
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
            String label = ITEMS[page * 8 + i].name().replace('_', ' ');
            graphics.drawCenteredString(client.font, label, x + (int) ((r + 12) * Math.sin(angle)),
                    y - 4 - (int) (r * Math.cos(angle)), selection == i ? 0xffffc853 : 0xffa4f4ff);
        }
        String title = PAGES[page] + (ordersOpen() ? "   " + Gamepad.hint(COMMANDS, "") + " Next" : "");
        graphics.drawCenteredString(client.font, title, x, y - 27, 0xff61f6ff);
        String confirm = ordersOpen() ? Gamepad.hint(FIRE, "") + " Confirm" : "Release";
        graphics.drawCenteredString(client.font, confirm, x, y - 12, 0xffffffff);
        graphics.drawCenteredString(client.font, Gamepad.hint(STOP, "") + " Cancel", x, y + 1, 0xff95cded);
        String lever = Gamepad.hint(DESCEND, "") + " -  Throttle  + " + Gamepad.hint(LIFT, "");
        graphics.drawCenteredString(client.font, lever, x, y + 14, 0xff95cded);
        if (ordersOpen()) {
            String handoff = Gamepad.hint(CHASE, "") + " Tap take / hold release";
            graphics.drawCenteredString(client.font, handoff, x, y + 28, 0xff95cded);
        }
    }
}
