package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.computer.LumenClient;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.menu.MenuSection;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * Lumen's AI page: where its answers come from (ADR-0136 D10). The typed console needs nothing; a local model runs on
 * this machine, outside the game; a cloud model is a provider the player consents to. Each choice says in a line what
 * it means, and the chosen one says whether it is ready and where it is set up.
 */
final class LumenAiPage implements MenuPage {

    private final VoidcraftMenuScreen screen;

    LumenAiPage(VoidcraftMenuScreen screen) {
        this.screen = screen;
    }

    @Override
    public void build(MenuForm form) {
        LumenSettings settings = LumenClient.get().settings();
        form.heading(Component.translatable("screen.voidcraft.menu.ai.title"),
                Component.translatable("screen.voidcraft.menu.ai.subtitle"));
        form.card(Component.translatable("screen.voidcraft.menu.ai.card.source"), () -> {
            for (LumenSettings.Mode mode : LumenSettings.Mode.values()) {
                boolean chosen = settings.mode() == mode;
                String id = mode.name().toLowerCase(Locale.ROOT);
                form.wide(box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.ai.choice." + id),
                        Component.translatable("screen.voidcraft.menu.ai.choice." + id + ".hint"),
                        chosen ? 0x7CE38B : 0x38E1FF, button -> {
                            LumenClient.get().saveSettings(LumenClient.get().settings().withMode(mode));
                            screen.rebuild();
                        }).selected(chosen));
                form.paragraph(Component.translatable("screen.voidcraft.menu.ai.choice." + id + ".about"),
                        chosen ? MenuForm.TEXT : MenuForm.NOTE);
            }
        });
        form.card(Component.translatable("screen.voidcraft.menu.ai.card.ready"), () -> {
            switch (settings.mode()) {
                case CONSOLE_ONLY -> form.paragraph(Component.translatable("screen.voidcraft.menu.ai.ready.typed"),
                        MenuForm.GOOD);
                case LOCAL -> {
                    form.paragraph(localReadiness(), MenuForm.TEXT);
                    LumenClient.get().local().ifPresent(runtime -> form.live(
                            Component.translatable("screen.voidcraft.menu.local.runtime"),
                            () -> Component.literal(runtime.status()), () -> MenuForm.TEXT));
                    form.wide(box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.ai.setup_local"),
                            button -> screen.show(MenuSection.LUMEN_LOCAL)));
                }
                case CLOUD -> {
                    form.paragraph(cloudReadiness(settings), MenuForm.TEXT);
                    form.wide(box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.ai.setup_cloud"),
                            button -> screen.show(MenuSection.LUMEN_CLOUD)));
                }
                default -> { }
            }
        });
    }

    private Component localReadiness() {
        LumenSettings settings = LumenClient.get().settings();
        Optional<LumenServices.LocalRuntime> runtime = LumenClient.get().local();
        if (runtime.isEmpty()) {
            return Component.translatable("screen.voidcraft.menu.local.unavailable");
        }
        Optional<LumenServices.LocalRuntime.Model> model = runtime.get().models().stream()
                .filter(each -> each.id().equals(settings.local().model())).findFirst();
        if (model.isEmpty()) {
            return Component.translatable("screen.voidcraft.menu.ai.ready.local_none");
        }
        Component files = model.get().downloadBytes() == 0
                ? Component.translatable("screen.voidcraft.menu.local.downloaded")
                : Component.translatable("screen.voidcraft.menu.local.to_download",
                        DownloadPlanRows.megabytes(model.get().downloadBytes()));
        return Component.translatable("screen.voidcraft.menu.ai.ready.local", model.get().name(), files);
    }

    private static Component cloudReadiness(LumenSettings settings) {
        LumenSettings.CloudProvider provider = settings.cloud().provider();
        return Component.translatable("screen.voidcraft.menu.ai.ready.cloud", LumenCloudPage.providerName(provider),
                settings.cloud().model(), Component.translatable(settings.consentedTo(provider)
                        ? "screen.voidcraft.menu.cloud.consent.given" : "screen.voidcraft.menu.cloud.consent.needed"));
    }
}
