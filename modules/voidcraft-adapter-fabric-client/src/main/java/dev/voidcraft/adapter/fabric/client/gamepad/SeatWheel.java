package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.client.gamepad.Pad.Action.*;

import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.gamepad.Profile;
import dev.voidcraft.client.seat.HoldTimer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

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

    private static final String[] PAGES = {"quick", "orders", "panels", "crew", "shields"};
    private static final Choice[] ITEMS = Choice.values();
    /** After a seat's own pages come the command wheel's, so that a pilot reaches every key a walker does. */
    private static final int ALL_PAGES = PAGES.length + new Profile().slots.length / PadWheel.KEYS;

    private final HoldTimer handoff = new HoldTimer(SeatInput.RELEASE_TICKS);
    private final PadWheel face = new PadWheel();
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
        face.reset();
    }

    void commands() {
        page = page % (ALL_PAGES - 1) + 1;
        selection = -1;
    }

    /** The stick, in every frame, so that the wheel answers at once. */
    void point(Sample now) {
        selection = face.point(now.lx(), now.ly(), now.rx(), now.ry(), selection);
    }

    void point(double x, double y) {
        selection = face.point(x, y, selection);
    }

    Choice selected() {
        return selection < 0 || page >= PAGES.length ? null : ITEMS[page * 8 + selection];
    }

    /** The command the chosen place holds on the pages behind a seat's own, or null. */
    String command() {
        return selection < 0 || page < PAGES.length ? null
                : Gamepad.profile().slots[(page - PAGES.length) * PadWheel.KEYS + selection];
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
        point(sample);
        if (ordersOpen() ? Gamepad.pressed(FIRE) : !held) {
            pending = selected();
            String command = command();
            if (pending == Choice.CONTROLS) {
                Minecraft.getInstance().setScreen(new Settings(null));
            }
            page = 0;
            selection = -1;
            face.reset();
            if (command != null) {
                Gamepad.command(command);
            }
        }
        return true;
    }

    void draw(GuiGraphics graphics, Minecraft client) {
        if (!SeatClientState.seated()) {
            return;
        }
        if (!open()) {
            PadArt.hints(graphics, client.font, Component.translatable("voidcraft.pad.hints.seat",
                    Gamepad.hint(WHEEL, ""), Gamepad.hint(COMMANDS, ""), Gamepad.hint(STOP, "")),
                    graphics.guiWidth(), graphics.guiHeight());
            return;
        }
        List<PadWheel.Key> keys = new ArrayList<>();
        for (int i = 0; i < PadWheel.KEYS; i++) {
            if (page < PAGES.length) {
                Choice choice = ITEMS[page * PadWheel.KEYS + i];
                keys.add(new PadWheel.Key(PadIcon.values()[choice.ordinal()], Component.translatable(
                        "voidcraft.pad.seat." + choice.name().toLowerCase(Locale.ROOT))));
            } else {
                keys.add(PadCommands.key(Gamepad.profile().slots[(page - PAGES.length) * PadWheel.KEYS + i]));
            }
        }
        String name = page < PAGES.length ? PAGES[page] : "commands";
        Component foot = ordersOpen()
                ? Component.translatable("voidcraft.pad.hints.orders", Gamepad.hint(FIRE, ""),
                        Gamepad.hint(STOP, ""), Gamepad.hint(COMMANDS, ""), Gamepad.hint(DESCEND, ""),
                        Gamepad.hint(LIFT, ""), Gamepad.hint(CHASE, ""))
                : Component.translatable("voidcraft.pad.hints.quick", Gamepad.hint(WHEEL, ""),
                        Gamepad.hint(STOP, ""), Gamepad.hint(DESCEND, ""), Gamepad.hint(LIFT, ""));
        face.draw(graphics, client.font, keys, selection, Component.translatable("voidcraft.pad.page." + name),
                Math.max(0, page - 1), ordersOpen() ? ALL_PAGES - 1 : 1, foot, releaseProgress());
    }
}
