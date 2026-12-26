package dev.voidcraft.adapter.fabric.client.planet;

import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;

/** Tells a player why a world of theirs stays closed (ADR-0163), and takes them back to their worlds. */
public final class LockedWorld {

    static final String TITLE = "voidcraft.planet.locked.title";

    private LockedWorld() {
    }

    /** From now on the game goes on when a world is refused. */
    public static void register() {
        PlanetWorldAccess.GLOBAL.showRefusalsTo(LockedWorld::show);
    }

    private static void show(PlanetWorldAccess.Closed closed) {
        Minecraft minecraft = Minecraft.getInstance();
        // Whoever asked for the world changes screens once they are refused. This one comes after theirs.
        minecraft.tell(() -> minecraft.setScreen(new AlertScreen(
                () -> minecraft.setScreen(new SelectWorldScreen(new TitleScreen())),
                Component.translatable(TITLE), Component.translatable(words(closed.why())))));
    }

    static String words(PlanetWorldAccess.Why why) {
        return "voidcraft.planet.locked." + why.name().toLowerCase(Locale.ROOT);
    }
}
