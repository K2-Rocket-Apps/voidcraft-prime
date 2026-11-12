package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.computer.LumenClient;
import dev.voidcraft.client.lumen.LumenServices;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;

/**
 * About Voidcraft, and where Lumen keeps everything on this machine: the mod's version, the settings file, the
 * conversation history, the downloaded runtimes and models, where API keys are kept, and the log, with keys that open
 * each folder. What to look at when something goes wrong.
 */
final class AboutPage implements MenuPage {

    private final VoidcraftMenuScreen screen;

    AboutPage(VoidcraftMenuScreen screen) {
        this.screen = screen;
    }

    @Override
    public void build(MenuForm form) {
        Path game = FabricLoader.getInstance().getGameDir();
        Path lumen = game.resolve("voidcraft").resolve("lumen");
        Path settings = LumenClient.get().settingsFile().orElse(FabricLoader.getInstance().getConfigDir()
                .resolve("voidcraft-lumen"));
        Path log = game.resolve("logs").resolve("latest.log");
        String version = FabricLoader.getInstance().getModContainer("voidcraft")
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("?");
        form.heading(Component.translatable("screen.voidcraft.menu.about.title"),
                Component.translatable("screen.voidcraft.menu.about.subtitle"));
        form.card(Component.translatable("screen.voidcraft.menu.about.card.version"), () -> {
            form.live(Component.translatable("screen.voidcraft.menu.about.version"), () -> Component.literal(version),
                    () -> MenuForm.TEXT);
            form.live(Component.translatable("screen.voidcraft.menu.about.minecraft"),
                    () -> Component.literal(SharedConstants.getCurrentVersion().getName()), () -> MenuForm.TEXT);
        });
        form.card(Component.translatable("screen.voidcraft.menu.about.card.files"), () -> {
            path(form, "settings", settings);
            path(form, "history", lumen.resolve("history"));
            path(form, "runtime", lumen);
            path(form, "log", log);
            form.paragraph(Component.translatable("screen.voidcraft.menu.about.keys"), MenuForm.LABEL);
            form.gap(-3);
            form.paragraph(LumenClient.get().keys().map(LumenServices.KeyVault::describe)
                    .orElse(Component.translatable("screen.voidcraft.menu.cloud.key.no_store").getString()),
                    MenuForm.NOTE);
            form.keys(null,
                    box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.about.open_lumen"),
                            Component.translatable("screen.voidcraft.menu.about.open_lumen.hint"), 0x38E1FF,
                            button -> open(lumen)),
                    box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.about.open_logs"),
                            Component.translatable("screen.voidcraft.menu.about.open_logs.hint"), 0x38E1FF,
                            button -> open(log.getParent())));
            form.wide(box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.about.open_settings"),
                    Component.translatable("screen.voidcraft.menu.about.open_settings.hint"), 0x38E1FF,
                    button -> open(settings.getParent())));
        });
        form.paragraph(Component.translatable("screen.voidcraft.menu.about.reporting"), MenuForm.NOTE);
    }

    private static void path(MenuForm form, String id, Path path) {
        form.paragraph(Component.translatable("screen.voidcraft.menu.about." + id), MenuForm.LABEL);
        form.gap(-3);
        form.paragraph(path.toAbsolutePath().normalize().toString(), MenuForm.NOTE);
    }

    private void open(Path directory) {
        try {
            Files.createDirectories(directory);
            Util.getPlatform().openFile(directory.toFile());
            screen.say(Component.translatable("screen.voidcraft.menu.about.opened", directory.toString()),
                    MenuForm.NOTE);
        } catch (IOException | RuntimeException failed) {
            screen.say(Component.translatable("screen.voidcraft.menu.about.open_failed", directory.toString()),
                    MenuForm.BAD);
        }
    }
}
