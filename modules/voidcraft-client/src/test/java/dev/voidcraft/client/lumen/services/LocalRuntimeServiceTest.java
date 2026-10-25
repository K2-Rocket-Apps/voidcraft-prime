package dev.voidcraft.client.lumen.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.runtime.GpuProbe;
import dev.voidcraft.client.lumen.runtime.HardwareProfile;
import dev.voidcraft.client.lumen.runtime.HttpTransport;
import dev.voidcraft.client.lumen.runtime.LlamaStartup;
import dev.voidcraft.client.lumen.runtime.ModelCatalog;
import dev.voidcraft.client.lumen.runtime.Platform;
import dev.voidcraft.client.lumen.runtime.Recommendation;
import dev.voidcraft.client.lumen.runtime.SherpaFixture;
import dev.voidcraft.client.lumen.runtime.SherpaInstall;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The local runtime as Lumen's screens use it: what a download would fetch, and nothing fetched unapproved. */
class LocalRuntimeServiceTest {

    @TempDir
    Path gameDir;

    private final HttpTransport noNetwork = request -> {
        throw new AssertionError("no request may be sent: " + request.uri());
    };
    private final ProcessRunner noProcesses = spec -> {
        throw new AssertionError("no process may be started: " + spec.command());
    };

    private LocalRuntimeService service() {
        // No graphics helper is found, so the scan starts no process either.
        return new LocalRuntimeService(gameDir, noProcesses, noNetwork, GpuProbe.Tools.NONE);
    }

    @Test
    @DisplayName("the speech plan is sherpa-onnx's two wheels and every Kokoro and Moonshine file, with sources")
    void speechPlan() {
        Assumptions.assumeTrue(Platform.current().flatMap(ModelCatalog::sherpaBuild).isPresent());
        List<LumenServices.LocalRuntime.PlannedFile> plan = service().plan(LocalRuntimeService.SPEECH);
        int expected = 2 + ModelCatalog.KOKORO.files().size() + ModelCatalog.MOONSHINE.files().size();
        assertEquals(expected, plan.size());
        assertTrue(plan.stream().anyMatch(file -> file.host().equals("files.pythonhosted.org")));
        assertTrue(plan.stream().anyMatch(file -> file.name().equals("model.onnx") && file.host().equals(
                "huggingface.co")));
        assertTrue(plan.stream().allMatch(file -> file.bytes() > 0 && !file.licence().isBlank()));
    }

    @Test
    @DisplayName("the wake plan is the keyword model, with the speech runtime and Moonshine only when they are missing")
    void wakePlan() throws Exception {
        Assumptions.assumeTrue(Platform.current().flatMap(ModelCatalog::sherpaBuild).isPresent());
        List<LumenServices.LocalRuntime.PlannedFile> plan = service().plan(LocalRuntimeService.WAKE);
        assertEquals(2 + ModelCatalog.MOONSHINE.files().size() + ModelCatalog.KWS_GIGASPEECH.files().size(),
                plan.size());
        assertTrue(plan.stream().noneMatch(file -> file.name().equals("model.onnx")),
                "no Kokoro: it hears, not speaks");
        assertEquals(4, plan.stream().filter(file -> file.host().equals("www.modelscope.cn")).count());
        // With voice already installed, only the keyword model is left to fetch: an install unpacked the old way, its
        // libraries not yet beside its programs, counts, because they are put there without a download (Issue #526).
        ModelCatalog.RuntimeBuild sherpa = Platform.current().flatMap(ModelCatalog::sherpaBuild).orElseThrow();
        SherpaFixture.unpacked(sherpa, service().layout().build(sherpa));
        for (ModelCatalog.CatalogFile file : ModelCatalog.MOONSHINE.files()) {
            Path target = service().layout().model(ModelCatalog.MOONSHINE).resolve(file.fileName());
            Files.createDirectories(target.getParent());
            try (RandomAccessFile handle = new RandomAccessFile(target.toFile(), "rw")) {
                handle.setLength(file.sizeBytes());
            }
        }
        assertEquals(ModelCatalog.KWS_GIGASPEECH.files().stream().map(ModelCatalog.CatalogFile::fileName).toList(),
                service().plan(LocalRuntimeService.WAKE).stream().map(LumenServices.LocalRuntime.PlannedFile::name)
                        .toList());
    }

    @Test
    @DisplayName("only its programs, without the core wheel's libraries anywhere, is not an install on Windows")
    void programsAloneAreNotAnInstall() throws Exception {
        ModelCatalog.RuntimeBuild sherpa = Platform.current().flatMap(ModelCatalog::sherpaBuild).orElse(null);
        Assumptions.assumeTrue(sherpa != null && sherpa.platform().os() == Platform.Os.WINDOWS);
        for (String program : sherpa.programs().keySet()) {
            Path path = service().layout().program(sherpa, program);
            Files.createDirectories(path.getParent());
            Files.writeString(path, "");
        }
        assertEquals(2, service().plan(LocalRuntimeService.WAKE).stream()
                .filter(file -> file.name().endsWith(".whl")).count(), "both wheels are fetched again");
    }

    @Test
    @DisplayName("the voice is given the version program, the libraries' folder and the repair, which repairs in place")
    void voicePathsAndRepair() throws Exception {
        ModelCatalog.RuntimeBuild sherpa = Platform.current().flatMap(ModelCatalog::sherpaBuild).orElse(null);
        Assumptions.assumeTrue(sherpa != null);
        LocalRuntimeService runtime = service();
        SherpaFixture.unpacked(sherpa, runtime.layout().build(sherpa));
        LocalVoice.Paths paths = runtime.voicePaths().orElseThrow();
        assertEquals(runtime.layout().program(sherpa, "sherpa-onnx-version"), paths.version());
        assertEquals(runtime.layout().libraries(sherpa), paths.libraries());
        boolean windows = sherpa.platform().os() == Platform.Os.WINDOWS;
        assertEquals(windows, paths.libraries().equals(paths.synthesizer().getParent()),
                "on Windows, and only there, the libraries are beside the programs");
        String repaired = paths.preparation().prepare();
        assertEquals(windows, repaired.startsWith("copied onnxruntime.dll"), repaired);
        assertEquals(SherpaInstall.State.READY, runtime.prepareSpeechRuntime().state());
        runtime.shutdown();
    }

    @Test
    @DisplayName("a file already present at its published size drops out of the plan, until a hash finds it damaged")
    void presentFilesDropOut() throws Exception {
        ModelCatalog.CatalogFile tokens = ModelCatalog.KOKORO.file("tokens.txt").orElseThrow();
        // Kokoro and Moonshine each ship a tokens.txt: only Kokoro's is put in place here.
        assertEquals(2, service().plan(LocalRuntimeService.SPEECH).stream()
                .filter(file -> file.name().equals("tokens.txt")).count());
        Path target = service().layout().model(ModelCatalog.KOKORO).resolve("tokens.txt");
        Files.createDirectories(target.getParent());
        try (RandomAccessFile file = new RandomAccessFile(target.toFile(), "rw")) {
            file.setLength(tokens.sizeBytes());
        }
        assertEquals(1, service().plan(LocalRuntimeService.SPEECH).stream()
                .filter(file -> file.name().equals("tokens.txt")).count());
    }

    @Test
    @DisplayName("nothing is downloaded that the player was not shown and did not approve")
    void approvalIsTheList() {
        LocalRuntimeService runtime = service();
        ExecutionException refused = assertThrows(ExecutionException.class, () -> runtime.download(
                LocalRuntimeService.SPEECH, List.of(), (fraction, line) -> { }, new CancelToken())
                .get(30, TimeUnit.SECONDS));
        assertTrue(refused.getCause().getMessage().contains("not in the plan you approved"),
                refused.getCause().getMessage());
        runtime.shutdown();
    }

    @Test
    @DisplayName("before anything is downloaded, every model needs a download and nothing runs")
    void freshMachine() throws Exception {
        LocalRuntimeService runtime = service();
        assertEquals(ModelCatalog.languageModels().size(), runtime.models().size());
        assertTrue(runtime.models().stream().allMatch(model -> model.downloadBytes() > 0));
        assertEquals("stopped", runtime.status());
        assertTrue(runtime.endpoint().isEmpty());
        ExecutionException refused = assertThrows(ExecutionException.class, () -> runtime.start(
                new LumenSettings.Local(ModelCatalog.GEMMA_4_E2B.id(), false, 0)).get(30, TimeUnit.SECONDS));
        assertTrue(refused.getCause().getMessage().contains("not installed")
                || refused.getCause().getMessage().contains("not downloaded"), refused.getCause().getMessage());
        assertFalse(runtime.hardware().isBlank());
        assertEquals("stopped", runtime.runState().state());
        runtime.shutdown();
    }

    // --------------------------------------------------------------------------------------------------------------
    // GPU builds and the backend the player chose
    // --------------------------------------------------------------------------------------------------------------

    private static final Platform WINDOWS = new Platform(Platform.Os.WINDOWS, Platform.Arch.X64);
    private static final ModelCatalog.RuntimeBuild CPU_BUILD = ModelCatalog.llamaBuild(WINDOWS,
            ModelCatalog.Accelerator.CPU).orElseThrow();
    private static final ModelCatalog.RuntimeBuild VULKAN_BUILD = ModelCatalog.llamaBuild(WINDOWS,
            ModelCatalog.Accelerator.VULKAN).orElseThrow();
    private static final String RTX = "NVIDIA GeForce RTX 4070 Laptop GPU";
    private static final String RADEON = "AMD Radeon(TM) Graphics";

    /** The recommendation for the RTX 4070 laptop, from the readings its scan made. */
    private static Recommendation laptop() {
        HardwareProfile.Gpu rtx = new HardwareProfile.Gpu(HardwareProfile.GpuVendor.NVIDIA, RTX,
                HardwareProfile.GpuKind.DISCRETE, OptionalLong.of(8_585_740_288L), OptionalLong.of(6_091L << 20),
                false, "617.14", HardwareProfile.VulkanSupport.EXPOSED, "10de:2820");
        HardwareProfile.Gpu radeon = new HardwareProfile.Gpu(HardwareProfile.GpuVendor.AMD, RADEON,
                HardwareProfile.GpuKind.INTEGRATED, OptionalLong.of(2_147_483_648L), OptionalLong.empty(), false,
                "32.0.32015.7029", HardwareProfile.VulkanSupport.EXPOSED, "1002:1900");
        return ModelCatalog.recommend(new HardwareProfile(Optional.of(WINDOWS), 16, OptionalLong.of(64L << 30),
                OptionalLong.of(40L << 30), OptionalLong.of(100L << 30), 4L << 30, List.of(rtx, radeon),
                new HardwareProfile.GpuScan(true, List.of())));
    }

    private static LumenSettings.Local local(LumenSettings.Backend backend) {
        return new LumenSettings.Local(ModelCatalog.GEMMA_4_E4B.id(), false, 0).withBackend(backend);
    }

    @Test
    @DisplayName("automatic runs the recommended Vulkan build on the RTX even when the processor build is also here")
    void automaticPrefersTheRecommendedGpuBuild() throws IOException {
        LocalRuntimeService.Choice choice = LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO), laptop(),
                WINDOWS, build -> true);
        assertEquals(VULKAN_BUILD, choice.build(), "the processor build sorted first no longer wins");
        assertTrue(choice.useGpu());
        assertEquals(Optional.of(RTX), choice.deviceName());
        assertFalse(choice.deviceChosenByPlayer());
        assertTrue(choice.gpuLayers().isEmpty(), "automatic layers: -ngl auto");
        assertTrue(choice.notes().isEmpty());
    }

    @Test
    @DisplayName("with only the processor build here, automatic runs it and says what to download")
    void automaticFallsBackAndSaysSo() throws IOException {
        LocalRuntimeService.Choice choice = LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO), laptop(),
                WINDOWS, Set.of(CPU_BUILD)::contains);
        assertEquals(CPU_BUILD, choice.build());
        assertFalse(choice.useGpu());
        assertTrue(choice.notes().get(0).contains("plan runtime-vulkan"), choice.notes().toString());
    }

    @Test
    @DisplayName("CPU runs the processor build, or keeps a GPU build off the GPU when it is the only one")
    void cpuIsHonoured() throws IOException {
        LocalRuntimeService.Choice both = LocalRuntimeService.choose(local(LumenSettings.Backend.CPU), laptop(),
                WINDOWS, build -> true);
        assertEquals(CPU_BUILD, both.build());
        assertFalse(both.useGpu());
        LocalRuntimeService.Choice vulkanOnly = LocalRuntimeService.choose(local(LumenSettings.Backend.CPU),
                laptop(), WINDOWS, Set.of(VULKAN_BUILD)::contains);
        assertEquals(VULKAN_BUILD, vulkanOnly.build());
        assertFalse(vulkanOnly.useGpu(), "--device none -ngl 0");
        assertTrue(vulkanOnly.notes().get(0).contains("--device none"));
    }

    @Test
    @DisplayName("Vulkan with a named GPU and layer count is passed on; a missing build or an absent backend fails")
    void vulkanIsHonoured() throws IOException {
        LocalRuntimeService.Choice igpu = LocalRuntimeService.choose(local(LumenSettings.Backend.VULKAN)
                .withDevice(RADEON).withGpuLayers(20), laptop(), WINDOWS, build -> true);
        assertEquals(VULKAN_BUILD, igpu.build());
        assertEquals(Optional.of(RADEON), igpu.deviceName());
        assertTrue(igpu.deviceChosenByPlayer());
        assertEquals(20, igpu.gpuLayers().getAsInt());
        IOException missing = assertThrows(IOException.class, () -> LocalRuntimeService.choose(
                local(LumenSettings.Backend.VULKAN), laptop(), WINDOWS, Set.of(CPU_BUILD)::contains));
        assertTrue(missing.getMessage().contains("plan runtime-vulkan"), missing.getMessage());
        IOException metal = assertThrows(IOException.class, () -> LocalRuntimeService.choose(
                local(LumenSettings.Backend.METAL), laptop(), WINDOWS, build -> true));
        assertTrue(metal.getMessage().contains("publishes no Metal build for windows-x64"), metal.getMessage());
        assertThrows(IOException.class, () -> LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO),
                laptop(), WINDOWS, build -> false));
    }

    @Test
    @DisplayName("a GPU is found among llama-server's devices by its driver's name; one the player named must be there")
    void devicesAreResolvedByName() throws IOException {
        List<LlamaStartup.Device> listed = List.of(new LlamaStartup.Device("Vulkan0", RTX, 7948, 7180),
                new LlamaStartup.Device("Vulkan1", RADEON, 48958, 46510));
        List<String> notes = new ArrayList<>();
        LocalRuntimeService.Choice named = LocalRuntimeService.choose(local(LumenSettings.Backend.VULKAN)
                .withDevice("AMD Radeon Graphics"), laptop(), WINDOWS, build -> true);
        assertEquals("Vulkan1", LocalRuntimeService.resolveDevice(named, listed, notes).orElseThrow().id(),
                "trademark marks do not matter");
        LocalRuntimeService.Choice gone = LocalRuntimeService.choose(local(LumenSettings.Backend.VULKAN)
                .withDevice("NVIDIA GeForce RTX 5090"), laptop(), WINDOWS, build -> true);
        IOException refused = assertThrows(IOException.class, () -> LocalRuntimeService.resolveDevice(gone, listed,
                notes));
        assertTrue(refused.getMessage().contains("it lists: " + RTX + " (Vulkan0), " + RADEON + " (Vulkan1)"),
                refused.getMessage());
        LocalRuntimeService.Choice advised = LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO), laptop(),
                WINDOWS, build -> true);
        assertEquals(Optional.empty(), LocalRuntimeService.resolveDevice(advised, List.of(), notes),
                "the recommendation's GPU not listed: llama.cpp chooses, and the status says so");
        assertTrue(notes.get(0).contains("does not list the " + RTX), notes.toString());
    }

    @Test
    @DisplayName("a language model's plan is its weights and the recommended build; a runtime plan is one build")
    void plansFetchWhatRuns() throws Exception {
        Assumptions.assumeTrue(Platform.current().flatMap(p -> ModelCatalog.llamaBuild(p,
                ModelCatalog.Accelerator.CPU)).isPresent());
        LocalRuntimeService runtime = service();
        runtime.hardwareScan().get(30, TimeUnit.SECONDS);
        List<String> names = runtime.plan(ModelCatalog.GEMMA_4_E4B.id()).stream()
                .map(LumenServices.LocalRuntime.PlannedFile::name).toList();
        assertTrue(names.contains("gemma-4-E4B-it-Q4_0.gguf"), names.toString());
        assertTrue(names.stream().noneMatch(name -> name.startsWith("mmproj")),
                "the projector is never loaded, so it is not downloaded: " + names);
        assertEquals(1, names.stream().filter(name -> name.startsWith("llama-" + ModelCatalog.LLAMA_RELEASE))
                .count(), names.toString());
        String cpu = LocalRuntimeService.runtimePlanId(ModelCatalog.Accelerator.CPU);
        assertEquals("runtime-cpu", cpu);
        List<LumenServices.LocalRuntime.PlannedFile> runtimeOnly = runtime.plan(cpu);
        assertEquals(1, runtimeOnly.size());
        assertTrue(runtimeOnly.get(0).name().startsWith("llama-" + ModelCatalog.LLAMA_RELEASE + "-bin-"));
        assertEquals(Optional.of(cpu), runtime.runtimePlan(local(LumenSettings.Backend.CPU)));
        ModelCatalog.RuntimeBuild build = ModelCatalog.llamaBuild(Platform.current().orElseThrow(),
                ModelCatalog.Accelerator.CPU).orElseThrow();
        Path server = runtime.layout().program(build, "llama-server");
        Files.createDirectories(server.getParent());
        Files.writeString(server, "");
        assertTrue(runtime.plan(cpu).isEmpty(), "an installed build is not fetched again");
        assertEquals(Optional.empty(), runtime.runtimePlan(local(LumenSettings.Backend.CPU)));
        assertTrue(runtime.backends().containsAll(List.of(LumenSettings.Backend.AUTO, LumenSettings.Backend.CPU)));
        assertFalse(runtime.scanning());
        runtime.shutdown();
    }

    // --------------------------------------------------------------------------------------------------------------
    // Review fixes: a stop during a start, device names, settings the advice cannot use
    // --------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Stop pressed while a start waits for the graphics scan launches no llama-server afterwards")
    void stopDuringStartLaunchesNothing() throws Exception {
        Optional<Platform> platform = Platform.current();
        Assumptions.assumeTrue(platform.isPresent() && platform.get().os() != Platform.Os.MACOS
                && ModelCatalog.llamaBuild(platform.get(), ModelCatalog.Accelerator.CPU).isPresent(),
                "the scan runs nvidia-smi on Windows and Linux, and the processor build exists there");
        java.util.concurrent.CountDownLatch scanning = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        List<List<String>> started = new java.util.concurrent.CopyOnWriteArrayList<>();
        ProcessRunner runner = spec -> {
            started.add(spec.command());
            boolean helper = spec.command().get(0).contains("nvidia-smi");
            if (helper) {
                scanning.countDown();
            }
            return new ProcessRunner.Running() {
                @Override
                public boolean alive() {
                    return false;
                }

                @Override
                public Optional<Integer> waitFor(long timeoutMillis) throws InterruptedException {
                    // The helper hangs until released; llama-server "exits while loading".
                    return helper && !release.await(timeoutMillis, TimeUnit.MILLISECONDS) ? Optional.empty()
                            : Optional.of(helper ? 0 : 1);
                }

                @Override
                public String stdout() {
                    return "";
                }

                @Override
                public String stderr() {
                    return helper ? "" : "llama_model_load: error loading model";
                }

                @Override
                public void stop() {
                }
            };
        };
        Path smi = Files.writeString(gameDir.resolve("nvidia-smi"), "");
        LocalRuntimeService runtime = new LocalRuntimeService(gameDir, runner, noNetwork,
                new GpuProbe.Tools(Optional.empty(), Optional.of(smi), Optional.empty()));
        installProcessorBuildAndE2b(runtime, platform.get());
        LumenSettings.Local settings = local(LumenSettings.Backend.CPU).withModel(ModelCatalog.GEMMA_4_E2B.id());

        java.util.concurrent.CompletableFuture<Void> start = runtime.start(settings);
        assertTrue(scanning.await(10, TimeUnit.SECONDS), "the start is waiting for the scan's nvidia-smi");
        runtime.stop();
        ExecutionException stopped = assertThrows(ExecutionException.class, () -> start.get(10, TimeUnit.SECONDS),
                "the stop ends the waiting start at once, not when the scan finishes");
        assertTrue(stopped.getCause() instanceof CancelToken.CancelledException, String.valueOf(stopped.getCause()));
        release.countDown();
        runtime.hardwareScan().get(10, TimeUnit.SECONDS);
        assertTrue(started.stream().noneMatch(command -> command.get(0).contains("llama-server")),
                "nothing was launched after the stop: " + started);
        assertEquals("stopped", runtime.status());

        // The same start, not stopped, does launch llama-server: the fixture would have caught a launch.
        ExecutionException loaded = assertThrows(ExecutionException.class, () -> runtime.start(settings)
                .get(30, TimeUnit.SECONDS));
        assertTrue(loaded.getCause().getMessage().contains("exited while loading"), loaded.getCause().getMessage());
        assertTrue(started.stream().anyMatch(command -> command.get(0).contains("llama-server")));
        runtime.shutdown();
    }

    /** A Mac with Apple silicon and 36 GiB, as its cheap probe describes it. */
    private static Recommendation mac() {
        Platform macArm = new Platform(Platform.Os.MACOS, Platform.Arch.ARM64);
        return ModelCatalog.recommend(new HardwareProfile(Optional.of(macArm), 10, OptionalLong.of(36L << 30),
                OptionalLong.of(20L << 30), OptionalLong.of(100L << 30), 4L << 30, List.of(new HardwareProfile.Gpu(
                        HardwareProfile.GpuVendor.APPLE, "Apple silicon (Metal)", OptionalLong.of(36L << 30), true)),
                new HardwareProfile.GpuScan(true, List.of())));
    }

    @Test
    @DisplayName("Metal is given no --device name, so no Mac start says llama-server does not list its GPU")
    void metalHasNoDeviceName() throws IOException {
        Platform macArm = new Platform(Platform.Os.MACOS, Platform.Arch.ARM64);
        LocalRuntimeService.Choice automatic = LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO), mac(),
                macArm, build -> true);
        assertEquals(ModelCatalog.Accelerator.METAL, automatic.build().accelerator());
        assertTrue(automatic.useGpu());
        assertEquals(Optional.empty(), automatic.deviceName(), "not \"Apple silicon (Metal)\"");
        List<String> notes = new ArrayList<>();
        assertEquals(Optional.empty(), LocalRuntimeService.resolveDevice(automatic, List.of(
                new LlamaStartup.Device("MTL0", "Apple M2 Pro", 27648, 27648)), notes));
        assertTrue(notes.isEmpty(), notes.toString());
        LocalRuntimeService.Choice named = LocalRuntimeService.choose(local(LumenSettings.Backend.METAL)
                .withDevice("Apple M2 Pro"), mac(), macArm, build -> true);
        assertEquals(Optional.empty(), named.deviceName());
        assertTrue(named.notes().get(0).contains("one GPU"), named.notes().toString());
        HardwareProfile.Gpu sysfs = new HardwareProfile.Gpu(HardwareProfile.GpuVendor.AMD, "AMD GPU",
                HardwareProfile.GpuKind.DISCRETE, OptionalLong.of(16L << 30), OptionalLong.empty(), false, "",
                HardwareProfile.VulkanSupport.UNKNOWN, "1002:744c");
        Platform linux = new Platform(Platform.Os.LINUX, Platform.Arch.X64);
        Recommendation unnamed = ModelCatalog.recommend(new HardwareProfile(Optional.of(linux), 16,
                OptionalLong.of(64L << 30), OptionalLong.empty(), OptionalLong.empty(), 4L << 30, List.of(sysfs),
                new HardwareProfile.GpuScan(true, List.of())));
        LocalRuntimeService.Choice linuxChoice = LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO),
                unnamed, linux, build -> true);
        assertTrue(linuxChoice.useGpu());
        assertEquals(Optional.empty(), linuxChoice.deviceName(), "a vendor's placeholder is no device name");
    }

    @Test
    @DisplayName("devices are matched by id first, then exactly by name (the freer of twins), and a chosen name"
            + " never loosely")
    void devicesByIdThenExactName() throws IOException {
        List<LlamaStartup.Device> twins = List.of(new LlamaStartup.Device("Vulkan0", RTX, 7948, 1200),
                new LlamaStartup.Device("Vulkan1", RTX, 7948, 7180),
                new LlamaStartup.Device("Vulkan2", RADEON, 48958, 46510));
        List<String> notes = new ArrayList<>();
        LocalRuntimeService.Choice advised = LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO), laptop(),
                WINDOWS, build -> true);
        assertEquals("Vulkan1", LocalRuntimeService.resolveDevice(advised, twins, notes).orElseThrow().id(),
                "of two identical cards, the one with the most memory free, as the recommendation chose");
        for (String asked : List.of("Vulkan0", "vulkan0", "Vulkan0 (" + RTX + ")")) {
            LocalRuntimeService.Choice byId = LocalRuntimeService.choose(local(LumenSettings.Backend.VULKAN)
                    .withDevice(asked), laptop(), WINDOWS, build -> true);
            assertEquals("Vulkan0", LocalRuntimeService.resolveDevice(byId, twins, notes).orElseThrow().id(), asked);
        }
        List<LlamaStartup.Device> ampere = List.of(new LlamaStartup.Device("Vulkan0", "NVIDIA GeForce RTX 3080",
                10240, 9000));
        LocalRuntimeService.Choice ti = LocalRuntimeService.choose(local(LumenSettings.Backend.VULKAN)
                .withDevice("NVIDIA GeForce RTX 3080 Ti"), laptop(), WINDOWS, build -> true);
        assertThrows(IOException.class, () -> LocalRuntimeService.resolveDevice(ti, ampere, notes),
                "a missing 3080 Ti is not the 3080 that is there");
        assertTrue(notes.isEmpty(), notes.toString());
    }

    @Test
    @DisplayName("Automatic on a machine the advice keeps on the processor says the GPU and layers set are unused")
    void automaticSaysWhatItIgnores() throws IOException {
        HardwareProfile.Gpu uhd = new HardwareProfile.Gpu(HardwareProfile.GpuVendor.INTEL, "Intel(R) UHD Graphics 620",
                HardwareProfile.GpuKind.INTEGRATED, OptionalLong.of(128L << 20), OptionalLong.empty(), false, "",
                HardwareProfile.VulkanSupport.EXPOSED, "8086:5917");
        Recommendation processor = ModelCatalog.recommend(new HardwareProfile(Optional.of(WINDOWS), 8,
                OptionalLong.of(32L << 30), OptionalLong.empty(), OptionalLong.empty(), 4L << 30, List.of(uhd),
                new HardwareProfile.GpuScan(true, List.of())));
        assertTrue(processor.gpu().isEmpty());
        LocalRuntimeService.Choice choice = LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO)
                .withDevice("Intel(R) UHD Graphics 620").withGpuLayers(20), processor, WINDOWS, build -> true);
        assertFalse(choice.useGpu());
        assertTrue(choice.notes().get(0).contains("choose Vulkan to use them"), choice.notes().toString());
        LocalRuntimeService.Choice plain = LocalRuntimeService.choose(local(LumenSettings.Backend.AUTO), processor,
                WINDOWS, build -> true);
        assertTrue(plain.notes().isEmpty(), "nothing set, nothing to say");
    }

    @Test
    @DisplayName("the graphics helpers are looked for on the scan's thread when it first runs, not at construction")
    void toolsAreFoundLazily() throws Exception {
        java.util.concurrent.atomic.AtomicInteger finds = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<String> thread =
                new java.util.concurrent.atomic.AtomicReference<>();
        LocalRuntimeService runtime = new LocalRuntimeService(gameDir, noProcesses, noNetwork, () -> {
            finds.incrementAndGet();
            thread.set(Thread.currentThread().getName());
            return GpuProbe.Tools.NONE;
        });
        assertEquals(0, finds.get(), "constructing the service, at game start, looks for nothing");
        runtime.hardwareScan().get(10, TimeUnit.SECONDS);
        runtime.rescanHardware().get(10, TimeUnit.SECONDS);
        assertEquals(1, finds.get(), "found once, then kept");
        assertEquals("voidcraft-lumen-gpu-scan", thread.get());
        assertTrue(LocalRuntimeService.SCAN_WAIT_SECONDS >= 3 * (GpuProbe.TOOL_TIMEOUT_SECONDS + 6),
                "a start waits out the scan's worst case: three helpers, each stopped and drained");
        runtime.shutdown();
    }

    // --------------------------------------------------------------------------------------------------------------
    // Second review: queued starts, launch threads, saved device ids, leftover servers, damaged files
    // --------------------------------------------------------------------------------------------------------------

    /**
     * Puts the processor build's program and Gemma 4 E2B's weights in place. The weights are a file of their published
     * size (sparse where the file system allows) with a {@code .verified} record, so the start's check passes without
     * hashing 2.8 GB.
     */
    private static void installProcessorBuildAndE2b(LocalRuntimeService runtime, Platform platform)
            throws IOException {
        ModelCatalog.RuntimeBuild cpu = ModelCatalog.llamaBuild(platform, ModelCatalog.Accelerator.CPU).orElseThrow();
        Path server = runtime.layout().program(cpu, "llama-server");
        Files.createDirectories(server.getParent());
        Files.writeString(server, "");
        ModelCatalog.CatalogFile weights = ModelCatalog.GEMMA_4_E2B.file(ModelCatalog.GEMMA_4_E2B.weightsFile()
                .orElseThrow()).orElseThrow();
        Path target = runtime.layout().model(ModelCatalog.GEMMA_4_E2B).resolve(weights.fileName());
        Files.createDirectories(target.getParent());
        try (RandomAccessFile file = new RandomAccessFile(target.toFile(), "rw")) {
            file.setLength(weights.sizeBytes());
        }
        Files.writeString(target.resolveSibling(weights.fileName() + ".verified"), weights.sha256() + " "
                + Files.size(target) + " " + Files.getLastModifiedTime(target).toMillis() + "\n");
    }

    /** A runner whose llama-server exits while loading (pid 777) and whose other programs succeed at once. */
    private static final class Launches implements ProcessRunner {

        final List<List<String>> commands = new java.util.concurrent.CopyOnWriteArrayList<>();

        long servers() {
            return commands.stream().filter(command -> command.get(0).contains("llama-server")
                    && command.contains("-m")).count();
        }

        @Override
        public Running start(Spec spec) {
            commands.add(spec.command());
            boolean server = spec.command().get(0).contains("llama-server");
            return new Running() {
                @Override
                public boolean alive() {
                    return false;
                }

                @Override
                public Optional<Integer> waitFor(long timeoutMillis) {
                    return Optional.of(server ? 1 : 0);
                }

                @Override
                public String stdout() {
                    return "";
                }

                @Override
                public String stderr() {
                    return server ? "llama_model_load: error loading model" : "";
                }

                @Override
                public java.util.OptionalLong pid() {
                    return server ? java.util.OptionalLong.of(777) : java.util.OptionalLong.empty();
                }

                @Override
                public void stop() {
                }
            };
        }
    }

    /** A transport whose first request waits until released, holding the runtime's one thread in a download. */
    private static final class HeldDownload implements HttpTransport {

        final java.util.concurrent.CountDownLatch inside = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);

        @Override
        public Response send(Request request) throws IOException, InterruptedException {
            inside.countDown();
            release.await();
            throw new IOException("offline (test)");
        }
    }

    private static Optional<Platform> withVulkanBuild() {
        return Platform.current().filter(p -> ModelCatalog.llamaBuild(p, ModelCatalog.Accelerator.VULKAN).isPresent()
                && ModelCatalog.llamaBuild(p, ModelCatalog.Accelerator.CPU).isPresent());
    }

    private java.util.concurrent.CompletableFuture<Void> holdTheRuntimeThread(LocalRuntimeService runtime,
            HeldDownload http) throws InterruptedException {
        String plan = LocalRuntimeService.runtimePlanId(ModelCatalog.Accelerator.VULKAN);
        java.util.concurrent.CompletableFuture<Void> download = runtime.download(plan, runtime.plan(plan),
                (fraction, line) -> { }, new CancelToken());
        assertTrue(http.inside.await(30, TimeUnit.SECONDS), "the download holds the runtime's thread");
        return download;
    }

    @Test
    @DisplayName("Stop pressed while a start waits behind a download launches nothing when the download ends")
    void stopOfAQueuedStart() throws Exception {
        Optional<Platform> platform = withVulkanBuild();
        Assumptions.assumeTrue(platform.isPresent(), "needs a Vulkan build to download and a processor build");
        Launches runner = new Launches();
        HeldDownload http = new HeldDownload();
        LocalRuntimeService runtime = new LocalRuntimeService(gameDir, runner, http, GpuProbe.Tools.NONE);
        installProcessorBuildAndE2b(runtime, platform.get());
        java.util.concurrent.CompletableFuture<Void> download = holdTheRuntimeThread(runtime, http);
        java.util.concurrent.CompletableFuture<Void> start = runtime.start(local(LumenSettings.Backend.CPU)
                .withModel(ModelCatalog.GEMMA_4_E2B.id()));
        runtime.stop();
        assertEquals("stopped", runtime.status());
        http.release.countDown();
        assertThrows(ExecutionException.class, () -> download.get(30, TimeUnit.SECONDS));
        ExecutionException cancelled = assertThrows(ExecutionException.class, () -> start.get(30, TimeUnit.SECONDS));
        assertTrue(cancelled.getCause() instanceof CancelToken.CancelledException, String.valueOf(cancelled));
        assertEquals(0, runner.servers(), "no llama-server once the queue drained: " + runner.commands);
        runtime.shutdown();
    }

    @Test
    @DisplayName("a second Start with the same settings while one is pending joins it: the model loads once")
    void doubleStartLoadsOnce() throws Exception {
        Optional<Platform> platform = withVulkanBuild();
        Assumptions.assumeTrue(platform.isPresent(), "needs a Vulkan build to download and a processor build");
        Launches runner = new Launches();
        HeldDownload http = new HeldDownload();
        LocalRuntimeService runtime = new LocalRuntimeService(gameDir, runner, http, GpuProbe.Tools.NONE);
        installProcessorBuildAndE2b(runtime, platform.get());
        holdTheRuntimeThread(runtime, http);
        LumenSettings.Local settings = local(LumenSettings.Backend.CPU).withModel(ModelCatalog.GEMMA_4_E2B.id());
        java.util.concurrent.CompletableFuture<Void> first = runtime.start(settings);
        java.util.concurrent.CompletableFuture<Void> second = runtime.start(settings);
        assertTrue(first == second, "the same start");
        http.release.countDown();
        ExecutionException loaded = assertThrows(ExecutionException.class, () -> first.get(30, TimeUnit.SECONDS));
        assertTrue(loaded.getCause().getMessage().contains("exited while loading"), loaded.getCause().getMessage());
        assertEquals(1, runner.servers(), "loaded once: " + runner.commands);
        java.util.concurrent.CompletableFuture<Void> other = runtime.start(settings.withThreads(1));
        assertTrue(other != first, "a start with other settings is a start of its own");
        runtime.shutdown();
    }

    @Test
    @DisplayName("the thread count is given at launch, never by a second load, and a value above the guard is named")
    void threadsAtLaunch() throws Exception {
        Optional<Platform> platform = Platform.current().filter(p -> ModelCatalog.llamaBuild(p,
                ModelCatalog.Accelerator.CPU).isPresent());
        Assumptions.assumeTrue(platform.isPresent());
        Launches runner = new Launches();
        LocalRuntimeService runtime = new LocalRuntimeService(gameDir, runner, noNetwork, GpuProbe.Tools.NONE);
        installProcessorBuildAndE2b(runtime, platform.get());
        LumenSettings.Local one = local(LumenSettings.Backend.CPU).withModel(ModelCatalog.GEMMA_4_E2B.id())
                .withThreads(1);
        assertThrows(ExecutionException.class, () -> runtime.start(one).get(30, TimeUnit.SECONDS));
        assertEquals(1, runner.servers());
        List<String> command = runner.commands.get(runner.commands.size() - 1);
        assertEquals("1", command.get(command.indexOf("-t") + 1));
        int most = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
        assertThrows(ExecutionException.class, () -> runtime.start(one.withThreads(256)).get(30, TimeUnit.SECONDS));
        command = runner.commands.get(runner.commands.size() - 1);
        assertEquals(Integer.toString(most), command.get(command.indexOf("-t") + 1));
        assertTrue(runtime.runState().problem().contains("You set 256 threads; at most " + most + " are used"),
                runtime.runState().problem());
        runtime.shutdown();
    }

    @Test
    @DisplayName("a llama-server an earlier game left running is ended at the next start, only if it is ours")
    void leftoverServerIsEnded() throws Exception {
        Optional<Platform> platform = Platform.current().filter(p -> ModelCatalog.llamaBuild(p,
                ModelCatalog.Accelerator.CPU).isPresent());
        Assumptions.assumeTrue(platform.isPresent());
        Launches runner = new Launches();
        List<Long> ended = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.Map<Long, LocalRuntimeService.ProcessTable.Running> alive = new java.util.concurrent
                .ConcurrentHashMap<>();
        LocalRuntimeService.ProcessTable table = new LocalRuntimeService.ProcessTable() {
            @Override
            public Optional<Running> find(long pid) {
                return Optional.ofNullable(alive.get(pid));
            }

            @Override
            public void end(long pid) {
                ended.add(pid);
                assertEquals(0, runner.servers(), "ended before the new server is launched");
            }
        };
        LocalRuntimeService runtime = new LocalRuntimeService(gameDir, runner, noNetwork, () -> GpuProbe.Tools.NONE,
                table);
        installProcessorBuildAndE2b(runtime, platform.get());
        Path ours = runtime.layout().program(ModelCatalog.llamaBuild(platform.get(), ModelCatalog.Accelerator.CPU)
                .orElseThrow(), "llama-server").toAbsolutePath().normalize();
        Files.createDirectories(runtime.serverRecord().getParent());
        Files.writeString(runtime.serverRecord(), "4242 1000 " + ours + "\n");
        alive.put(4242L, new LocalRuntimeService.ProcessTable.Running(ours.toString(), 1000));
        LumenSettings.Local settings = local(LumenSettings.Backend.CPU).withModel(ModelCatalog.GEMMA_4_E2B.id());
        assertThrows(ExecutionException.class, () -> runtime.start(settings).get(30, TimeUnit.SECONDS));
        assertEquals(List.of(4242L), ended);
        assertTrue(runtime.runState().problem().contains("Stopped a llama-server an earlier game left running"),
                runtime.runState().problem());
        assertTrue(Files.readString(runtime.serverRecord()).startsWith("777 -1 " + ours),
                "the new launch is recorded in its place");

        // The same id, now another program (the id was reused), or the same program started at another time: not ours.
        Files.writeString(runtime.serverRecord(), "4243 1000 " + ours + "\n");
        alive.put(4243L, new LocalRuntimeService.ProcessTable.Running("C:\\Windows\\notepad.exe", 1000));
        assertThrows(ExecutionException.class, () -> runtime.start(settings.withThreads(1)).get(30, TimeUnit.SECONDS));
        Files.writeString(runtime.serverRecord(), "4244 1000 " + ours + "\n");
        alive.put(4244L, new LocalRuntimeService.ProcessTable.Running(ours.toString(), 2000));
        assertThrows(ExecutionException.class, () -> runtime.start(settings.withThreads(2)).get(30, TimeUnit.SECONDS));
        assertEquals(List.of(4242L), ended, "a reused id is never ended");
        runtime.shutdown();
    }

    @Test
    @DisplayName("a file of the right size that fails its SHA-256 is planned as missing, after one hash off-thread")
    void damagedFileIsPlannedAgain() throws Exception {
        Assumptions.assumeTrue(Platform.current().flatMap(ModelCatalog::sherpaBuild).isPresent());
        LocalRuntimeService runtime = service();
        ModelCatalog.CatalogFile tokens = ModelCatalog.KOKORO.file("tokens.txt").orElseThrow();
        Path target = runtime.layout().model(ModelCatalog.KOKORO).resolve("tokens.txt");
        Files.createDirectories(target.getParent());
        Files.write(target, new byte[(int) tokens.sizeBytes()]);
        long kokoroTokens = runtime.plan(LocalRuntimeService.SPEECH).stream()
                .filter(file -> file.name().equals("tokens.txt")).count();
        assertEquals(1, kokoroTokens, "counted present until its hash says otherwise (Moonshine's is still missing)");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (runtime.plan(LocalRuntimeService.SPEECH).stream().filter(file -> file.name().equals("tokens.txt"))
                .count() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(2, runtime.plan(LocalRuntimeService.SPEECH).stream()
                .filter(file -> file.name().equals("tokens.txt")).count(), "the damaged file is to be fetched again");
        runtime.shutdown();
    }

    @Test
    @DisplayName("a start refuses weights that fail their SHA-256 instead of loading them")
    void damagedWeightsAreRefused() throws Exception {
        Optional<Platform> platform = Platform.current().filter(p -> ModelCatalog.llamaBuild(p,
                ModelCatalog.Accelerator.CPU).isPresent());
        Assumptions.assumeTrue(platform.isPresent());
        Launches runner = new Launches();
        LocalRuntimeService runtime = new LocalRuntimeService(gameDir, runner, noNetwork, GpuProbe.Tools.NONE);
        installProcessorBuildAndE2b(runtime, platform.get());
        ModelCatalog.CatalogFile weights = ModelCatalog.GEMMA_4_E2B.file(ModelCatalog.GEMMA_4_E2B.weightsFile()
                .orElseThrow()).orElseThrow();
        Files.delete(runtime.layout().model(ModelCatalog.GEMMA_4_E2B).resolve(weights.fileName() + ".verified"));
        ExecutionException refused = assertThrows(ExecutionException.class, () -> runtime.start(
                local(LumenSettings.Backend.CPU).withModel(ModelCatalog.GEMMA_4_E2B.id())).get(120, TimeUnit.SECONDS));
        assertTrue(refused.getCause().getMessage().contains("damaged"), refused.getCause().getMessage());
        assertEquals(0, runner.servers(), "a damaged model is never loaded");
        runtime.shutdown();
    }

    @Test
    @DisplayName("a saved \"Vulkan1 (name)\" is that card only while it still is: after a swap the name decides")
    void savedIdMustStillBeThatCard() throws IOException {
        List<String> notes = new ArrayList<>();
        LocalRuntimeService.Choice saved = LocalRuntimeService.choose(local(LumenSettings.Backend.VULKAN)
                .withDevice("Vulkan1 (NVIDIA GeForce RTX 3090)"), laptop(), WINDOWS, build -> true);
        List<LlamaStartup.Device> renumbered = List.of(new LlamaStartup.Device("Vulkan0", "NVIDIA GeForce RTX 3090",
                24576, 23000), new LlamaStartup.Device("Vulkan1", RTX, 7948, 7180));
        assertEquals("Vulkan0", LocalRuntimeService.resolveDevice(saved, renumbered, notes).orElseThrow().id(),
                "the 3090, wherever it is listed now");
        List<LlamaStartup.Device> swapped = List.of(new LlamaStartup.Device("Vulkan0", RADEON, 48958, 46510),
                new LlamaStartup.Device("Vulkan1", RTX, 7948, 7180));
        IOException missing = assertThrows(IOException.class, () -> LocalRuntimeService.resolveDevice(saved, swapped,
                notes));
        assertTrue(missing.getMessage().contains("Vulkan1 (NVIDIA GeForce RTX 3090)"), missing.getMessage());
        assertEquals("Vulkan1", LocalRuntimeService.resolveDevice(saved, List.of(new LlamaStartup.Device("Vulkan1",
                "NVIDIA GeForce RTX 3090", 24576, 23000)), notes).orElseThrow().id());
    }
}
