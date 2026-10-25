package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.computer.LumenClient;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.runtime.Recommendation;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Lumen's Local AI page (ADR-0136 D10): this machine and the model it is advised to run, with the reasons; the model
 * chosen, whether it thinks first and how many threads it takes; its download, file by file, approved by the player;
 * and {@code llama-server}, started, stopped and measured outside the game.
 */
final class LumenLocalPage implements MenuPage {

    private final VoidcraftMenuScreen screen;
    private volatile Component runLine = Component.empty();
    private volatile int runArgb = MenuForm.NOTE;
    private boolean adviceShown;

    LumenLocalPage(VoidcraftMenuScreen screen) {
        this.screen = screen;
    }

    @Override
    public void build(MenuForm form) {
        form.heading(Component.translatable("screen.voidcraft.menu.local.title"),
                Component.translatable("screen.voidcraft.menu.local.subtitle"));
        Optional<LumenServices.LocalRuntime> runtime = LumenClient.get().local();
        if (runtime.isEmpty()) {
            form.paragraph(Component.translatable("screen.voidcraft.menu.local.unavailable"), MenuForm.WARN);
            return;
        }
        LumenServices.LocalRuntime local = runtime.get();
        LumenSettings settings = LumenClient.get().settings();
        form.card(Component.translatable("screen.voidcraft.menu.local.card.machine"), () -> {
            form.paragraph(local.hardware(), MenuForm.TEXT);
            Optional<Recommendation> advice = LumenMachine.recommendation();
            adviceShown = advice.isPresent();
            if (advice.isEmpty()) {
                form.paragraph(Component.translatable("screen.voidcraft.menu.local.reading"), MenuForm.NOTE);
            } else {
                form.paragraph(advice.get().headline(), advice.get().verdict() == Recommendation.Verdict.RECOMMENDED
                        ? MenuForm.GOOD : MenuForm.WARN);
                for (String reason : advice.get().reasons()) {
                    form.paragraph("• " + reason, MenuForm.NOTE);
                }
            }
        });
        List<LumenServices.LocalRuntime.Model> models = local.models();
        if (models.isEmpty()) {
            form.paragraph(Component.translatable("screen.voidcraft.menu.local.no_models"), MenuForm.WARN);
            return;
        }
        int chosenIndex = 0;
        for (int index = 0; index < models.size(); index++) {
            if (models.get(index).id().equals(settings.local().model())) {
                chosenIndex = index;
            }
        }
        LumenServices.LocalRuntime.Model chosen = models.get(chosenIndex);
        int selected = chosenIndex;
        form.card(Component.translatable("screen.voidcraft.menu.local.card.model"), () -> {
            List<Component> names = new ArrayList<>();
            for (LumenServices.LocalRuntime.Model model : models) {
                names.add(model.recommended() ? Component.translatable("screen.voidcraft.menu.local.recommended",
                        model.name()) : Component.literal(model.name()));
            }
            form.row(Component.translatable("screen.voidcraft.lumen_settings.local_model"), box -> MenuPage.choice(box,
                    names, selected, index -> {
                        LumenSettings now = LumenClient.get().settings();
                        LumenClient.get().saveSettings(now.withLocal(now.local().withModel(models.get(index).id())));
                        screen.rebuild();
                    }));
            form.help(chosen.downloadBytes() == 0 ? Component.translatable("screen.voidcraft.menu.local.ready")
                    : Component.translatable("screen.voidcraft.menu.local.to_download",
                            DownloadPlanRows.megabytes(chosen.downloadBytes())));
            form.row(Component.translatable("screen.voidcraft.lumen_settings.thinking"), box -> MenuPage.toggle(box,
                    settings.local().thinking(), on -> {
                        LumenSettings now = LumenClient.get().settings();
                        LumenClient.get().saveSettings(now.withLocal(now.local().withThinking(on)));
                    }));
            form.help(Component.translatable("screen.voidcraft.menu.local.thinking.help"));
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            form.row(Component.translatable("screen.voidcraft.menu.local.threads"), box -> new HoloSlider(box.x(),
                    box.y(), box.width(), box.height(), settings.local().threads() / (double) cores,
                    value -> threadsLabel((int) Math.round(value * cores)), value -> {
                        LumenSettings now = LumenClient.get().settings();
                        LumenClient.get().saveSettings(now.withLocal(now.local().withThreads(
                                Math.min(256, (int) Math.round(value * cores)))));
                    }));
            form.help(Component.translatable("screen.voidcraft.menu.local.threads.help", cores));
            // Issue #526 (GPU): the runtime's backend (AUTO, CPU or VULKAN), its device and the GPU layers belong here,
            // as rows like the threads row above, once LumenSettings.Local and the runtime carry them.
        });
        if (chosen.downloadBytes() > 0 || LumenDownload.get().running(chosen.id())) {
            form.card(Component.translatable("screen.voidcraft.menu.local.card.download"), () ->
                    DownloadPlanRows.build(form, screen, local, chosen.id(), Component.literal(chosen.name())));
        }
        form.card(Component.translatable("screen.voidcraft.menu.local.card.runtime"), () -> {
            form.live(Component.translatable("screen.voidcraft.menu.local.runtime"),
                    () -> Component.literal(local.status()), () -> statusArgb(local.status()));
            form.keys(null,
                    box -> MenuPage.key(box, Component.translatable("screen.voidcraft.lumen_settings.start"),
                            Component.translatable("screen.voidcraft.menu.local.start.hint"), 0x7CE38B,
                            button -> start(local)),
                    box -> MenuPage.key(box, Component.translatable("screen.voidcraft.lumen_settings.stop"),
                            Component.translatable("screen.voidcraft.menu.local.stop.hint"), 0xFF8A65, button -> {
                                local.stop();
                                say(Component.translatable("screen.voidcraft.menu.local.stopped"), MenuForm.NOTE);
                            }),
                    box -> MenuPage.key(box, Component.translatable("screen.voidcraft.lumen_settings.benchmark"),
                            Component.translatable("screen.voidcraft.menu.local.benchmark.hint"), 0x38E1FF,
                            button -> benchmark(local)));
            form.liveParagraph(2, () -> runLine, () -> runArgb);
        });
    }

    private static Component threadsLabel(int threads) {
        return threads <= 0 ? Component.translatable("screen.voidcraft.menu.local.threads.auto")
                : Component.translatable("screen.voidcraft.menu.local.threads.count", threads);
    }

    private static int statusArgb(String status) {
        String lower = status.toLowerCase(Locale.ROOT);
        if (lower.startsWith("ready")) {
            return MenuForm.GOOD;
        }
        return lower.startsWith("stopped") ? MenuForm.NOTE : lower.contains("(") ? MenuForm.WARN : MenuForm.TEXT;
    }

    private void start(LumenServices.LocalRuntime local) {
        say(Component.translatable("screen.voidcraft.menu.local.starting"), MenuForm.NOTE);
        local.start(LumenClient.get().settings().local()).whenComplete((done, failure) -> Minecraft.getInstance()
                .execute(() -> {
                    if (failure == null) {
                        say(Component.translatable("screen.voidcraft.menu.local.running"), MenuForm.GOOD);
                    } else {
                        Throwable cause = Optional.ofNullable(failure.getCause()).orElse(failure);
                        say(Component.translatable("screen.voidcraft.menu.local.start_failed",
                                Optional.ofNullable(cause.getMessage()).orElse(cause.getClass().getSimpleName())),
                                MenuForm.BAD);
                    }
                }));
    }

    private void benchmark(LumenServices.LocalRuntime local) {
        say(Component.translatable("screen.voidcraft.menu.local.measuring"), MenuForm.NOTE);
        local.benchmark().whenComplete((line, failure) -> Minecraft.getInstance().execute(() -> {
            if (failure == null) {
                say(Component.literal(line), MenuForm.GOOD);
            } else {
                say(Component.translatable("screen.voidcraft.menu.local.benchmark_failed"), MenuForm.WARN);
            }
        }));
    }

    private void say(Component line, int argb) {
        runLine = line;
        runArgb = argb;
    }

    @Override
    public void tick() {
        if (!adviceShown && LumenMachine.recommendation().isPresent()) {
            screen.rebuild();
        }
    }
}
