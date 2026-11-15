package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.client.lumen.LumenServices;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * A download as the Voidcraft menu shows it (ADR-0136 D10): every file it would fetch, its size, where it comes from
 * and its licence, then <i>Approve download</i>, and once approved its progress and how it ended. Nothing is fetched
 * before the press, and only the files shown.
 */
final class DownloadPlanRows {

    private DownloadPlanRows() {
    }

    /**
     * @param form the page's column
     * @param screen the menu, rebuilt when the download ends
     * @param runtime the local runtime
     * @param planId the plan: a model's id, a runtime build's plan, {@code speech} or {@code wake}
     * @param what what the files are for, such as "Gemma 4 E2B"
     * @return whether anything is left to download
     */
    static boolean build(MenuForm form, VoidcraftMenuScreen screen, LumenServices.LocalRuntime runtime, String planId,
            Component what) {
        return build(form, screen, runtime, planId, what, () -> { });
    }

    /**
     * @param form the page's column
     * @param screen the menu, rebuilt when the download ends
     * @param runtime the local runtime
     * @param planId the plan: a model's id, a runtime build's plan, {@code speech} or {@code wake}
     * @param what what the files are for, such as "Gemma 4 E2B"
     * @param afterDownload run on the game's thread when the download ends, whether or not the menu is still open,
     *     such as checking the speech runtime again
     * @return whether anything is left to download
     */
    static boolean build(MenuForm form, VoidcraftMenuScreen screen, LumenServices.LocalRuntime runtime, String planId,
            Component what, Runnable afterDownload) {
        LumenDownload download = LumenDownload.get();
        boolean running = download.running(planId);
        List<LumenServices.LocalRuntime.PlannedFile> plan = runtime.plan(planId);
        if (plan.isEmpty() && !running) {
            download.ended(planId).ifPresent(ended -> form.paragraph(ended, download.failed() ? MenuForm.BAD
                    : MenuForm.GOOD));
            return false;
        }
        long total = plan.stream().mapToLong(LumenServices.LocalRuntime.PlannedFile::bytes).sum();
        form.paragraph(Component.translatable("screen.voidcraft.menu.download.intro", what, megabytes(total)),
                MenuForm.TEXT);
        for (LumenServices.LocalRuntime.PlannedFile file : plan) {
            form.file(file.name(), megabytes(file.bytes()) + "  ·  " + file.host() + "  ·  "
                    + file.licence());
        }
        boolean other = download.running() && !running;
        form.wide(box -> {
            Component label = Component.translatable(running ? "screen.voidcraft.lumen_settings.cancel_download"
                    : "screen.voidcraft.lumen_settings.approve_download");
            Component hint = Component.translatable(other ? "screen.voidcraft.menu.download.busy"
                    : running ? "screen.voidcraft.menu.download.cancel_hint"
                    : "screen.voidcraft.menu.download.approve_hint");
            var key = MenuPage.key(box, label, hint, running ? 0xFF8A65 : 0x7CE38B, button -> {
                if (download.running(planId)) {
                    download.cancel();
                } else {
                    download.start(runtime, planId, plan, () -> {
                        afterDownload.run();
                        if (Minecraft.getInstance().screen == screen) {
                            screen.rebuild();
                        }
                    });
                    screen.rebuild();
                }
            });
            key.active = !other;
            return key;
        });
        if (running) {
            form.bar(download::fraction, () -> 0xFF7CE38B);
            form.liveParagraph(1, () -> Component.literal(download.line()), () -> MenuForm.TEXT);
        } else {
            download.ended(planId).ifPresent(ended -> form.paragraph(ended, download.failed() ? MenuForm.BAD
                    : MenuForm.NOTE));
        }
        return true;
    }

    /**
     * @param bytes a size
     * @return it in megabytes to one decimal, or in kilobytes below a tenth of a megabyte
     */
    static String megabytes(long bytes) {
        if (bytes < 102_400) {
            return String.format(Locale.ROOT, "%.0f KB", Math.max(1, bytes) / 1_024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1_048_576.0);
    }
}
