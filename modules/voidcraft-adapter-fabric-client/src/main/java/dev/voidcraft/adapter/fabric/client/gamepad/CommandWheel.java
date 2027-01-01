package dev.voidcraft.adapter.fabric.client.gamepad;

import static dev.voidcraft.client.gamepad.Pad.Action.CROUCH;
import static dev.voidcraft.client.gamepad.Pad.Action.GUIDE;
import static dev.voidcraft.client.gamepad.Pad.Action.JUMP;
import static dev.voidcraft.client.gamepad.Pad.Action.SLOT_LEFT;
import static dev.voidcraft.client.gamepad.Pad.Action.SLOT_RIGHT;

import dev.voidcraft.client.gamepad.Pad.Sample;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Every key the pad has no button for, on foot. Held, it is pointed at with the right stick, so that the left one goes
 * on walking, and letting go chooses. A short tap keeps it open until a button chooses or cancels.
 */
final class CommandWheel {

    private static final int TAP_TICKS = 5;

    private final PadWheel face = new PadWheel("voidcraft.pad.wheel.point_right");
    private boolean open;
    private boolean stays;
    private int ticks;
    private int page;
    private int chosen = -1;

    boolean open() {
        return open;
    }

    void reset() {
        open = false;
        stays = false;
        chosen = -1;
        face.reset();
    }

    /** The stick, in every frame, so that the wheel answers at once. */
    void frame(Sample now) {
        chosen = face.point(now.rx(), now.ry(), chosen);
    }

    /** @return the command that was chosen in this tick, or null */
    String tick(String[] slots) {
        if (!open) {
            if (!Gamepad.pressed(GUIDE)) {
                return null;
            }
            open = true;
            ticks = 0;
        } else if (Gamepad.pressed(CROUCH) || stays && Gamepad.pressed(GUIDE)) {
            reset();
            return null;
        }
        ticks++;
        int pages = slots.length / PadWheel.KEYS;
        int turn = (Gamepad.pressed(SLOT_RIGHT) ? 1 : 0) - (Gamepad.pressed(SLOT_LEFT) ? 1 : 0);
        if (turn != 0) {
            page = Math.floorMod(page + turn, pages);
            chosen = -1;
        }
        boolean let = !stays && !Gamepad.held(GUIDE);
        if (let && chosen < 0 && ticks <= TAP_TICKS) {
            stays = true;
            return null;
        }
        if (let || stays && Gamepad.pressed(JUMP)) {
            String command = chosen < 0 ? null : slots[page * PadWheel.KEYS + chosen];
            reset();
            return command;
        }
        return null;
    }

    void draw(GuiGraphics g, Minecraft client, String[] slots) {
        List<PadWheel.Key> keys = new ArrayList<>();
        for (int i = 0; i < PadWheel.KEYS; i++) {
            keys.add(PadCommands.key(slots[page * PadWheel.KEYS + i]));
        }
        Component foot = stays
                ? Component.translatable("voidcraft.pad.wheel.stays", Gamepad.hint(JUMP, ""), Gamepad.hint(CROUCH, ""),
                        Gamepad.hint(SLOT_LEFT, ""), Gamepad.hint(SLOT_RIGHT, ""))
                : Component.translatable("voidcraft.pad.wheel.held", Gamepad.hint(GUIDE, ""),
                        Gamepad.hint(CROUCH, ""), Gamepad.hint(SLOT_LEFT, ""), Gamepad.hint(SLOT_RIGHT, ""));
        face.draw(g, client.font, keys, chosen, Component.translatable("voidcraft.pad.wheel.commands"), page,
                slots.length / PadWheel.KEYS, foot, 0);
    }
}
