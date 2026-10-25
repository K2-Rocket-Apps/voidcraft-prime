package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.computer.LumenClient;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lumen's Local AI page (ADR-0136 D10, Issue #526): this machine, every graphics adapter the scan found and what the
 * recommendation decided for each, the model it is advised to run and why; the model chosen, whether it thinks first,
 * how many threads it takes, and the player's override of where it runs (backend, device, GPU layers); its download,
 * file by file, with the runtime build the chosen backend needs; and {@code llama-server}, started, stopped and
 * measured outside the game, with what it really loaded read back from its own startup log.
 */
final class LumenLocalPage implements MenuPage {

    /** The GPU layers slider's steps: automatic, 0 to 99, then all. */
    private static final int LAYER_STEPS = 101;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");

    /** Where the Stop key's stop runs, one at a time. */
    private static final ExecutorService STOPPER = Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "voidcraft-lumen-stop");
        thread.setDaemon(true);
        return thread;
    });

    private final VoidcraftMenuScreen screen;
    private volatile Component runLine = Component.empty();
    private volatile int runArgb = MenuForm.NOTE;
    private boolean scanningWhenBuilt;
    private boolean stoppedWhenBuilt = true;
    private boolean scanOpen;
    private LumenServices.LocalRuntime.RunState run = new LumenServices.LocalRuntime.RunState("stopped", "", "", "",
            "", -1, -1, "", "");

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
        run = local.runState();
        form.card(Component.translatable("screen.voidcraft.menu.local.card.machine"), () -> machineRows(form, local));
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
                        save(local().withModel(models.get(index).id()));
                        screen.rebuild();
                    }));
            form.help(chosen.downloadBytes() == 0 ? Component.translatable("screen.voidcraft.menu.local.ready")
                    : Component.translatable("screen.voidcraft.menu.local.to_download",
                            DownloadPlanRows.megabytes(chosen.downloadBytes())));
            form.row(Component.translatable("screen.voidcraft.lumen_settings.thinking"), box -> MenuPage.toggle(box,
                    settings.local().thinking(), on -> save(local().withThinking(on))));
            form.help(Component.translatable("screen.voidcraft.menu.local.thinking.help"));
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            form.row(Component.translatable("screen.voidcraft.menu.local.threads"), box -> new HoloSlider(box.x(),
                    box.y(), box.width(), box.height(), settings.local().threads() / (double) cores,
                    value -> threadsLabel((int) Math.round(value * cores)),
                    value -> save(local().withThreads(Math.min(256, (int) Math.round(value * cores))))));
            form.help(Component.translatable("screen.voidcraft.menu.local.threads.help", cores));
            overrideRows(form, local, settings.local());
        });
        Optional<String> runtimePlan = local.runtimePlan(settings.local());
        boolean modelMissing = chosen.downloadBytes() > 0 || LumenDownload.get().running(chosen.id());
        // The model's own plan fetches the recommended build already; the backend's build is listed only when the
        // model's plan would not fetch it.
        boolean buildMissing = runtimePlan.isPresent() && (!modelMissing
                || !names(local.plan(chosen.id())).containsAll(names(local.plan(runtimePlan.get()))));
        if (modelMissing || buildMissing) {
            form.card(Component.translatable("screen.voidcraft.menu.local.card.download"), () -> {
                if (modelMissing) {
                    DownloadPlanRows.build(form, screen, local, chosen.id(), Component.literal(chosen.name()));
                }
                if (buildMissing) {
                    // The backend the player chose needs a llama-server build the model's own plan does not fetch.
                    LumenSettings.Backend backend = settings.local().backend();
                    DownloadPlanRows.build(form, screen, local, runtimePlan.get(), backend == LumenSettings.Backend.AUTO
                            ? Component.translatable("screen.voidcraft.menu.local.build.auto")
                            : Component.translatable("screen.voidcraft.menu.local.build", backendName(backend)));
                }
            });
        }
        form.card(Component.translatable("screen.voidcraft.menu.local.card.runtime"), () -> runtimeRows(form, local));
    }

    private void machineRows(MenuForm form, LumenServices.LocalRuntime local) {
        form.paragraph(local.hardware(), MenuForm.TEXT);
        scanningWhenBuilt = local.scanning();
        if (scanningWhenBuilt) {
            form.paragraph(Component.translatable("screen.voidcraft.menu.local.scanning"), MenuForm.NOTE);
        } else {
            String advice = local.advice();
            if (!advice.isBlank()) {
                boolean recommends = local.models().stream().anyMatch(LumenServices.LocalRuntime.Model::recommended);
                form.paragraph(advice, recommends ? MenuForm.GOOD : MenuForm.WARN);
            }
            for (String reason : local.adviceReasons()) {
                form.paragraph("• " + reason, MenuForm.NOTE);
            }
            List<LumenServices.LocalRuntime.Adapter> adapters = local.adapters();
            if (adapters.isEmpty()) {
                form.paragraph(Component.translatable("screen.voidcraft.menu.local.no_adapters"), MenuForm.NOTE);
            }
            for (LumenServices.LocalRuntime.Adapter adapter : adapters) {
                // The description begins with the name the entry's title already shows.
                String about = adapter.description().startsWith(adapter.name())
                        ? adapter.description().substring(adapter.name().length()).strip() : adapter.description();
                List<String> lines = new ArrayList<>();
                if (!about.isEmpty()) {
                    lines.add(about);
                }
                lines.add(adapter.reason());
                form.entry(adapter.name(), adapter.used() ? MenuForm.GOOD : MenuForm.TEXT, lines);
            }
        }
        form.details(scanOpen, () -> {
            scanOpen = !scanOpen;
            screen.rebuild();
        }, scanningWhenBuilt ? List.of() : local.scanNotes());
        form.keys(null, box -> {
            var rescan = MenuPage.key(box, Component.translatable("screen.voidcraft.menu.local.rescan"),
                    Component.translatable("screen.voidcraft.menu.local.rescan.hint"), 0x38E1FF, button -> {
                        local.rescan().whenComplete((done, failure) -> Minecraft.getInstance().execute(() -> {
                            if (Minecraft.getInstance().screen == screen) {
                                screen.rebuild();
                            }
                        }));
                        screen.rebuild();
                    });
            rescan.active = !scanningWhenBuilt;
            return rescan;
        });
    }

    /** Where the model runs, when the player overrides the recommendation: backend, device and GPU layers. */
    private void overrideRows(MenuForm form, LumenServices.LocalRuntime local, LumenSettings.Local now) {
        List<LumenSettings.Backend> backends = local.backends();
        List<Component> backendNames = new ArrayList<>();
        int backendIndex = 0;
        for (int index = 0; index < backends.size(); index++) {
            backendNames.add(backendName(backends.get(index)));
            if (backends.get(index) == now.backend()) {
                backendIndex = index;
            }
        }
        int chosenBackend = backendIndex;
        form.row(Component.translatable("screen.voidcraft.menu.local.backend"), box -> MenuPage.choice(box,
                backendNames, chosenBackend, index -> {
                    save(local().withBackend(backends.get(index)));
                    screen.rebuild();
                }));
        form.help(Component.translatable("screen.voidcraft.menu.local.backend.help"));
        boolean gpu = backends.contains(LumenSettings.Backend.VULKAN) || backends.contains(LumenSettings.Backend.METAL);
        if (!gpu || now.backend() == LumenSettings.Backend.CPU) {
            return;
        }
        List<String> devices = local.devices();
        if (!devices.isEmpty()) {
            List<String> values = new ArrayList<>();
            values.add("");
            values.addAll(devices);
            if (!now.device().isEmpty() && !values.contains(now.device())) {
                // A device chosen on another day that the scan no longer finds stays shown, so it can be put back.
                values.add(now.device());
            }
            List<Component> deviceNames = new ArrayList<>();
            values.forEach(value -> deviceNames.add(value.isEmpty()
                    ? Component.translatable("screen.voidcraft.menu.local.device.auto") : Component.literal(value)));
            int deviceIndex = Math.max(0, values.indexOf(now.device()));
            form.row(Component.translatable("screen.voidcraft.menu.local.device"), box -> MenuPage.choice(box,
                    deviceNames, deviceIndex, index -> save(local().withDevice(values.get(index)))));
        }
        form.row(Component.translatable("screen.voidcraft.menu.local.layers"), box -> new HoloSlider(box.x(),
                box.y(), box.width(), box.height(), layerPosition(now.gpuLayers()),
                value -> layersLabel(layersAt(value)), value -> save(local().withGpuLayers(layersAt(value)))));
        form.help(Component.translatable("screen.voidcraft.menu.local.layers.help"));
    }

    private void runtimeRows(MenuForm form, LumenServices.LocalRuntime local) {
        form.live(Component.translatable("screen.voidcraft.menu.local.runtime"), () -> Component.literal(run.state()),
                () -> statusArgb(run.state()));
        stoppedWhenBuilt = stopped(run);
        if (!stoppedWhenBuilt) {
            // What llama-server itself said it loaded, once it is running: not what was asked of it.
            runRow(form, "model", 1, state -> state.model());
            runRow(form, "backend", 1, state -> state.backend());
            runRow(form, "device", 1, state -> state.device());
            runRow(form, "offload", 2, state -> state.offload().isEmpty() && state.gpuLayers() >= 0
                    ? Component.translatable("screen.voidcraft.menu.local.run.layers", state.gpuLayers(),
                            state.layers() < 0 ? "?" : Integer.toString(state.layers())).getString()
                    : state.offload());
            runRow(form, "speed", 1, state -> state.speed());
        }
        if (!run.problem().isEmpty() || !stoppedWhenBuilt) {
            form.live(Component.translatable("screen.voidcraft.menu.local.run.problem"),
                    () -> Component.literal(run.problem().isEmpty() ? "-" : run.problem()),
                    () -> run.problem().isEmpty() ? MenuForm.NOTE : MenuForm.WARN, 3);
        }
        form.keys(null,
                box -> MenuPage.key(box, Component.translatable("screen.voidcraft.lumen_settings.start"),
                        Component.translatable("screen.voidcraft.menu.local.start.hint"), 0x7CE38B,
                        button -> start(local)),
                box -> MenuPage.key(box, Component.translatable("screen.voidcraft.lumen_settings.stop"),
                        Component.translatable("screen.voidcraft.menu.local.stop.hint"), 0xFF8A65,
                        button -> stop(local)),
                box -> MenuPage.key(box, Component.translatable("screen.voidcraft.lumen_settings.benchmark"),
                        Component.translatable("screen.voidcraft.menu.local.benchmark.hint"), 0x38E1FF,
                        button -> benchmark(local)));
        form.liveParagraph(2, () -> runLine, () -> runArgb);
    }

    /** One line of what the running model really is, a dash until the server has said it. */
    private void runRow(MenuForm form, String id, int lines,
            Function<LumenServices.LocalRuntime.RunState, String> value) {
        form.live(Component.translatable("screen.voidcraft.menu.local.run." + id), () -> {
            String said = value.apply(run);
            return Component.literal(said == null || said.isBlank() ? "-" : said);
        }, () -> MenuForm.TEXT, lines);
    }

    private static Set<String> names(List<LumenServices.LocalRuntime.PlannedFile> plan) {
        Set<String> names = new HashSet<>();
        plan.forEach(file -> names.add(file.name()));
        return names;
    }

    private static boolean stopped(LumenServices.LocalRuntime.RunState state) {
        return state.state().toLowerCase(Locale.ROOT).startsWith("stopped");
    }

    /**
     * @param backend a backend
     * @return its name, as the page shows it
     */
    static Component backendName(LumenSettings.Backend backend) {
        return Component.translatable("screen.voidcraft.menu.local.backend." + backend.name().toLowerCase(Locale.ROOT));
    }

    private static double layerPosition(int layers) {
        if (layers == LumenSettings.Local.AUTO_LAYERS) {
            return 0.0;
        }
        return layers >= LAYER_STEPS - 1 ? 1.0 : (layers + 1) / (double) LAYER_STEPS;
    }

    private static int layersAt(double position) {
        int step = (int) Math.round(position * LAYER_STEPS);
        if (step <= 0) {
            return LumenSettings.Local.AUTO_LAYERS;
        }
        return step >= LAYER_STEPS ? LumenSettings.Local.MAX_GPU_LAYERS : step - 1;
    }

    private static Component layersLabel(int layers) {
        if (layers == LumenSettings.Local.AUTO_LAYERS) {
            return Component.translatable("screen.voidcraft.menu.local.layers.auto");
        }
        if (layers == 0) {
            return Component.translatable("screen.voidcraft.menu.local.layers.none");
        }
        return layers >= LumenSettings.Local.MAX_GPU_LAYERS
                ? Component.translatable("screen.voidcraft.menu.local.layers.all")
                : Component.translatable("screen.voidcraft.menu.local.layers.count", layers);
    }

    private static Component threadsLabel(int threads) {
        return threads <= 0 ? Component.translatable("screen.voidcraft.menu.local.threads.auto")
                : Component.translatable("screen.voidcraft.menu.local.threads.count", threads);
    }

    private static int statusArgb(String state) {
        String lower = state.toLowerCase(Locale.ROOT);
        if (lower.startsWith("ready")) {
            return MenuForm.GOOD;
        }
        if (lower.startsWith("failed")) {
            return MenuForm.BAD;
        }
        return lower.startsWith("stopped") ? MenuForm.NOTE : MenuForm.WARN;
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

    /** Stops the model server on a thread of its own: stopping waits for the process to end, never the game. */
    private void stop(LumenServices.LocalRuntime local) {
        say(Component.translatable("screen.voidcraft.menu.local.stopping"), MenuForm.NOTE);
        CompletableFuture.runAsync(local::stop, STOPPER).whenComplete((done, failure) -> Minecraft.getInstance()
                .execute(() -> {
                    if (failure == null) {
                        say(Component.translatable("screen.voidcraft.menu.local.stopped"), MenuForm.NOTE);
                    } else {
                        LOG.warn("the local model did not stop", failure);
                        say(Component.translatable("screen.voidcraft.menu.local.stop_failed"), MenuForm.BAD);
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
        Optional<LumenServices.LocalRuntime> runtime = LumenClient.get().local();
        if (runtime.isEmpty()) {
            return;
        }
        run = runtime.get().runState();
        if (scanningWhenBuilt && !runtime.get().scanning() || stoppedWhenBuilt != stopped(run)) {
            // The graphics scan ended (the adapters and the advice changed with it), or the model started or stopped.
            screen.rebuild();
        }
    }

    private static LumenSettings.Local local() {
        return LumenClient.get().settings().local();
    }

    private static void save(LumenSettings.Local next) {
        LumenSettings now = LumenClient.get().settings();
        LumenClient.get().saveSettings(now.withLocal(next));
    }
}
