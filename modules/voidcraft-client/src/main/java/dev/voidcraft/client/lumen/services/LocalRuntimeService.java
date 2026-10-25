package dev.voidcraft.client.lumen.services;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.runtime.Archives;
import dev.voidcraft.client.lumen.runtime.Benchmark;
import dev.voidcraft.client.lumen.runtime.DownloadPlan;
import dev.voidcraft.client.lumen.runtime.Downloader;
import dev.voidcraft.client.lumen.runtime.GpuProbe;
import dev.voidcraft.client.lumen.runtime.HardwareProfile;
import dev.voidcraft.client.lumen.runtime.HttpTransport;
import dev.voidcraft.client.lumen.runtime.LlamaServerSupervisor;
import dev.voidcraft.client.lumen.runtime.LlamaStartup;
import dev.voidcraft.client.lumen.runtime.ModelCatalog;
import dev.voidcraft.client.lumen.runtime.Platform;
import dev.voidcraft.client.lumen.runtime.Recommendation;
import dev.voidcraft.client.lumen.runtime.RuntimeLayout;
import dev.voidcraft.client.lumen.runtime.SherpaInstall;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The local model runtime on the player's machine (ADR-0136 D10): what this machine can run, the exact files a model
 * needs, their approved download and installation, and {@code llama-server} running outside the game.
 *
 * <p><b>Two kinds of download.</b> A language model needs its {@code llama-server} build and its weights; speech
 * ({@link #SPEECH}) needs sherpa-onnx's programs and the Kokoro and Moonshine models; the wake word ({@link #WAKE})
 * needs the keyword-spotting model, the same programs and Moonshine. A {@code llama-server} build on its own is the
 * plan {@link #runtimePlanId}. Each is planned, shown to the player file by file, and fetched only after the player
 * approves exactly the files they were shown. Archives are verified, unpacked into the runtime directory and then
 * deleted.
 *
 * <p><b>Cheap to show, and honest.</b> Planning for the screen never hashes: a file at its published size counts as
 * present when its {@code .verified} record matches it, or when a hash already made of it, at that size and
 * modification time, passed. A file at its size with neither is hashed on a thread of its own, and one that fails its
 * SHA-256 is planned as missing from then on, so it is shown, approved and replaced. Downloading re-plans with full
 * SHA-256 checks and refuses if anything would be fetched that the player was not shown, and a start checks the
 * model's weights before it loads them.
 *
 * <p><b>One start at a time.</b> Start and Stop act on the caller's thread: a start queued behind a download, a
 * benchmark or another start is cancelled by a Stop pressed before it runs, and a second Start with the same settings
 * while one is pending or loading joins it rather than loading the model twice. A {@code llama-server} left running
 * by a game that ended without stopping it (a crash, a killed launcher) is recorded by process id and command and
 * stopped at the next start, if it is still ours.
 *
 * <p><b>The graphics scan.</b> The first time the screen asks about this machine, {@link GpuProbe#scan} runs on a
 * thread of its own (its helpers are bounded, so it ends in seconds), and its result is kept until
 * {@link #rescanHardware()}; nothing is started while the game merely runs. A start waits for it, at most
 * {@value #SCAN_WAIT_SECONDS} s.
 *
 * <p><b>The backend is honoured.</b> {@link LumenSettings.Local#backend()} picks the build: the recommendation's, the
 * processor, Vulkan or Metal, and a missing build is reported, never silently replaced; the device and layer count go
 * to {@code llama-server} as {@code --device} and {@code -ngl}. The projector is never loaded: Lumen sends the model
 * text only, and on the RTX 4070 Laptop GPU E4B's projector took 738 MiB of GPU memory more. What the server then
 * says about where the model went is read back from its startup log and reported by {@link #status()} and
 * {@link #runState()}.
 */
public final class LocalRuntimeService implements LumenServices.LocalRuntime {

    /** The plan id for the speech runtime and its models. */
    public static final String SPEECH = "speech";

    /**
     * The plan id for the wake word (Issue #522, ADR-0139): the keyword-spotting model, with sherpa-onnx's programs and
     * the Moonshine recognizer the wake word hands its words to, when either is not already here.
     */
    public static final String WAKE = "wake";

    /** The prefix of the plan ids for one {@code llama-server} build: {@code runtime-cpu}, {@code runtime-vulkan}. */
    public static final String RUNTIME_PLAN_PREFIX = "runtime-";

    /** The context the local model runs with, in tokens. */
    public static final int CONTEXT_TOKENS = 8_192;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen/voice");

    /**
     * How long a start waits for the graphics scan before deciding with what is known: longer than the scan's worst
     * case, three helpers each stopped at {@value GpuProbe#TOOL_TIMEOUT_SECONDS} s and then given 4 s to end and 2 s
     * to drain their output (78 s).
     */
    static final long SCAN_WAIT_SECONDS = 90;

    /** How long {@code llama-server --list-devices} may take. */
    static final Duration LIST_DEVICES_TIMEOUT = Duration.ofSeconds(30);

    private final Path gameDir;
    private final RuntimeLayout layout;
    private final ProcessRunner runner;
    private final HttpTransport http;
    private final java.util.function.Supplier<GpuProbe.Tools> toolFinder;
    private GpuProbe.Tools tools;
    private final ExecutorService work;
    private final ExecutorService scanner;
    private final Object scanLock = new Object();
    private CompletableFuture<HardwareProfile> scan;
    private volatile HardwareProfile hardware;
    private volatile LlamaServerSupervisor server;
    private volatile Launch launch;
    private volatile CancelToken serving = new CancelToken();
    private volatile String lastBenchmark = "";
    /** Guards {@link #stops}, {@link #server} and {@link #serving} between a start and a stop. */
    private final Object startLock = new Object();
    /** Counts {@link #stop()} calls, so a start that waited through one knows it was stopped. */
    private long stops;
    /** What {@code llama-server --list-devices} last printed, for telling identical cards apart by id. */
    private volatile List<LlamaStartup.Device> lastListed = List.of();
    /** The start that has not finished yet, and the settings it was asked with; guarded by {@link #startLock}. */
    private CompletableFuture<Void> pendingStart;
    private LumenSettings.Local pendingSettings;
    private final ProcessTable processes;
    private final ExecutorService verifier;
    /** Each hashed file's verdict at the size and modification time it was hashed at. */
    private final java.util.Map<Path, Verdict> verdicts = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<Path> verifying = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** A file's SHA-256 verdict, valid while its size and modification time are these. */
    private record Verdict(long size, long modified, boolean matches) {
    }

    /**
     * The operating system's processes, as the leftover-server check reads and ends them; a seam so tests can name
     * processes that are not there.
     */
    interface ProcessTable {

        /** The real processes, through {@link ProcessHandle}. */
        ProcessTable SYSTEM = new ProcessTable() {
            @Override
            public Optional<Running> find(long pid) {
                return ProcessHandle.of(pid).filter(ProcessHandle::isAlive).map(handle -> new Running(
                        handle.info().command().orElse(""),
                        handle.info().startInstant().map(java.time.Instant::toEpochMilli).orElse(-1L)));
            }

            @Override
            public void end(long pid) {
                ProcessHandle.of(pid).ifPresent(handle -> {
                    handle.destroy();
                    try {
                        handle.onExit().get(2, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    } catch (ExecutionException | TimeoutException stillThere) {
                        // It did not leave politely.
                    }
                    if (handle.isAlive()) {
                        handle.destroyForcibly();
                    }
                });
            }
        };

        /**
         * @param command its executable's path
         * @param startMillis when it started, -1 when unknown
         */
        record Running(String command, long startMillis) {
        }

        /**
         * @param pid a process id
         * @return the process, when it is alive
         */
        Optional<Running> find(long pid);

        /**
         * Ends a process: politely, then forcibly.
         *
         * @param pid its id
         */
        void end(long pid);
    }

    /**
     * @param gameDir the game directory
     * @param runner starts the runtime's programs and the graphics scan's helpers
     * @param http the download and health-check transport
     */
    public LocalRuntimeService(Path gameDir, ProcessRunner runner, HttpTransport http) {
        // The helpers are looked for on the scan's own thread, the first time a scan runs, never at game start: a
        // PATH entry on an unreachable drive could otherwise stall the client's start.
        this(gameDir, runner, http, () -> Platform.current().map(p -> GpuProbe.Tools.find(p, System.getenv()))
                .orElse(GpuProbe.Tools.NONE));
    }

    LocalRuntimeService(Path gameDir, ProcessRunner runner, HttpTransport http, GpuProbe.Tools tools) {
        this(gameDir, runner, http, () -> tools);
        Objects.requireNonNull(tools, "tools");
    }

    LocalRuntimeService(Path gameDir, ProcessRunner runner, HttpTransport http,
            java.util.function.Supplier<GpuProbe.Tools> toolFinder) {
        this(gameDir, runner, http, toolFinder, ProcessTable.SYSTEM);
    }

    LocalRuntimeService(Path gameDir, ProcessRunner runner, HttpTransport http,
            java.util.function.Supplier<GpuProbe.Tools> toolFinder, ProcessTable processes) {
        this.processes = Objects.requireNonNull(processes, "processes");
        this.gameDir = Objects.requireNonNull(gameDir, "gameDir");
        this.layout = RuntimeLayout.under(gameDir);
        this.runner = Objects.requireNonNull(runner, "runner");
        this.http = Objects.requireNonNull(http, "http");
        this.toolFinder = Objects.requireNonNull(toolFinder, "toolFinder");
        this.work = daemon("voidcraft-lumen-runtime");
        this.scanner = daemon("voidcraft-lumen-gpu-scan");
        this.verifier = daemon("voidcraft-lumen-verify");
        this.hardware = HardwareProfile.probe(gameDir);
    }

    private static ExecutorService daemon(String name) {
        return Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    /** @return where everything lives */
    public RuntimeLayout layout() {
        return layout;
    }

    /**
     * Reads the graphics adapters again, as when a driver was installed or an external GPU plugged in while the game
     * ran. A scan already running is returned rather than doubled.
     *
     * @return the machine as the scan found it
     */
    public CompletableFuture<HardwareProfile> rescanHardware() {
        synchronized (scanLock) {
            if (scan != null && !scan.isDone()) {
                return scan;
            }
            CompletableFuture<HardwareProfile> next = CompletableFuture.supplyAsync(() -> {
                if (tools == null) {
                    tools = toolFinder.get();
                }
                HardwareProfile scanned = GpuProbe.scan(HardwareProfile.probe(gameDir), runner, tools);
                hardware = scanned;
                return scanned;
            }, scanner);
            scan = next;
            return next;
        }
    }

    /** @return the scan, started now if none has run */
    public CompletableFuture<HardwareProfile> hardwareScan() {
        synchronized (scanLock) {
            return scan != null ? scan : rescanHardware();
        }
    }

    /** @return the machine as last read: the cheap probe until the first scan finishes */
    public HardwareProfile hardwareProfile() {
        hardwareScan();
        return hardware;
    }

    /** @return the recommendation for the machine as last read */
    public Recommendation recommendation() {
        return ModelCatalog.recommend(hardwareProfile());
    }

    @Override
    public String hardware() {
        String summary = hardwareProfile().summary();
        return scanning() ? summary + " (scanning graphics adapters...)" : summary;
    }

    @Override
    public boolean scanning() {
        synchronized (scanLock) {
            return scan != null && !scan.isDone();
        }
    }

    @Override
    public CompletableFuture<Void> rescan() {
        return rescanHardware().thenApply(scanned -> null);
    }

    @Override
    public List<Model> models() {
        Recommendation advice = recommendation();
        List<Model> models = new ArrayList<>();
        for (ModelCatalog.ModelEntry entry : ModelCatalog.languageModels()) {
            long missing = missing(plannedFiles(entry.id(), advice));
            boolean recommended = advice.model().filter(model -> model.id().equals(entry.id())).isPresent();
            models.add(new Model(entry.id(), entry.name(), missing, entry.audioInput(), recommended));
        }
        return models;
    }

    @Override
    public String advice() {
        return recommendation().headline();
    }

    @Override
    public List<String> adviceReasons() {
        return recommendation().reasons();
    }

    @Override
    public List<String> scanNotes() {
        return hardwareProfile().scan().notes();
    }

    @Override
    public List<Adapter> adapters() {
        List<Adapter> adapters = new ArrayList<>();
        for (Recommendation.AdapterVerdict verdict : recommendation().adapters()) {
            adapters.add(new Adapter(verdict.gpu().name(), verdict.gpu().label(), verdict.used(), verdict.reason()));
        }
        return adapters;
    }

    @Override
    public List<LumenSettings.Backend> backends() {
        Optional<Platform> platform = hardware.platform();
        List<LumenSettings.Backend> backends = new ArrayList<>(List.of(LumenSettings.Backend.AUTO,
                LumenSettings.Backend.CPU));
        if (platform.flatMap(p -> ModelCatalog.llamaBuild(p, ModelCatalog.Accelerator.VULKAN)).isPresent()) {
            backends.add(LumenSettings.Backend.VULKAN);
        }
        if (platform.flatMap(p -> ModelCatalog.llamaBuild(p, ModelCatalog.Accelerator.METAL)).isPresent()) {
            backends.add(LumenSettings.Backend.METAL);
        }
        return List.copyOf(backends);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Only GPUs a device can be chosen among are offered: a Mac's one GPU and an adapter known only by its vendor
     * ("AMD GPU", when sysfs named it and nothing else did) are not, since {@code llama-server} lists neither by that
     * name. Two cards of one name are offered once by name and, once a start has listed them, again by
     * {@code llama-server}'s id, as {@code Vulkan1 (NVIDIA GeForce RTX 4070)}, which {@link #resolveDevice} accepts.
     */
    @Override
    public List<String> devices() {
        List<String> names = new ArrayList<>();
        List<String> twice = new ArrayList<>();
        for (HardwareProfile.Gpu gpu : hardwareProfile().gpus()) {
            if (gpu.vulkan() == HardwareProfile.VulkanSupport.NOT_EXPOSED || !gpu.deviceNamed()) {
                continue;
            }
            if (names.contains(gpu.name())) {
                twice.add(gpu.name());
            } else {
                names.add(gpu.name());
            }
        }
        for (LlamaStartup.Device listed : lastListed) {
            if (twice.stream().anyMatch(name -> normalise(name).equals(normalise(listed.name())))) {
                names.add(listed.id() + " (" + listed.name() + ")");
            }
        }
        return List.copyOf(names);
    }

    @Override
    public Optional<String> runtimePlan(LumenSettings.Local settings) {
        Optional<ModelCatalog.Accelerator> wanted = wantedAccelerator(settings.backend(), recommendation());
        Optional<Platform> platform = hardware.platform();
        if (wanted.isEmpty() || platform.isEmpty()) {
            return Optional.empty();
        }
        Optional<ModelCatalog.RuntimeBuild> build = ModelCatalog.llamaBuild(platform.get(), wanted.get());
        if (build.isEmpty() || installed(build.get())) {
            return Optional.empty();
        }
        return Optional.of(runtimePlanId(wanted.get()));
    }

    /**
     * @param accelerator a {@code llama-server} build's accelerator
     * @return the plan id that downloads that build alone
     */
    public static String runtimePlanId(ModelCatalog.Accelerator accelerator) {
        return RUNTIME_PLAN_PREFIX + accelerator.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public List<PlannedFile> plan(String modelId) {
        List<PlannedFile> plan = new ArrayList<>();
        for (Wanted wanted : plannedFiles(modelId, recommendation())) {
            if (!present(wanted)) {
                plan.add(new PlannedFile(wanted.file().fileName(), wanted.file().host(), wanted.file().sizeBytes(),
                        wanted.file().licence()));
            }
        }
        return plan;
    }

    @Override
    public CompletableFuture<Void> download(String modelId, List<PlannedFile> approved,
            LumenServices.Progress progress, CancelToken cancel) {
        return CompletableFuture.runAsync(() -> {
            try {
                install(modelId, approved, progress, cancel);
            } catch (IOException failed) {
                throw new java.util.concurrent.CompletionException(failed);
            }
        }, work);
    }

    private void install(String modelId, List<PlannedFile> approved, LumenServices.Progress progress,
            CancelToken cancel) throws IOException {
        layout.createDirectories();
        List<Wanted> wanted = plannedFiles(modelId, recommendation());
        Downloader downloader = new Downloader(http);
        progress.update(0, "Checking what is already here...");
        DownloadPlan plan = downloader.plan(toDownloader(wanted), cancel);
        Set<String> shown = new LinkedHashSet<>();
        approved.forEach(file -> shown.add(file.name()));
        for (DownloadPlan.Item item : plan.toFetch()) {
            // The plan hashed every file of its size: one it would fetch again failed its SHA-256, and is shown as
            // missing from now on.
            boolean damaged = Downloader.presence(item.file(), item.target()) != Downloader.Presence.MISSING;
            if (damaged) {
                remember(item.target(), false);
            }
            if (!shown.contains(item.file().fileName())) {
                throw new IOException(item.file().fileName() + (damaged ? " is damaged (its SHA-256 does not match)"
                        + " and would be downloaded again" : " would be downloaded") + ", but was not in the plan you"
                        + " approved; look at the plan again.");
            }
        }
        downloader.download(plan, plan.approve(), new Downloader.Listener() {
            @Override
            public void progress(DownloadPlan.Item item, long fileBytes, long planBytes, long planTotal) {
                progress.update(planTotal == 0 ? 1 : (double) planBytes / planTotal,
                        "Downloading " + item.file().fileName());
            }
        }, cancel);
        // Issue #526: a speech download unpacks and prepares the sherpa-onnx build under that build's lock, so the
        // voice's own check, which holds it too, never runs a program half unpacked or copies a library beside this
        // one.
        boolean speech = modelId.equals(SPEECH) || modelId.equals(WAKE);
        Optional<ModelCatalog.RuntimeBuild> sherpa = speech ? Platform.current().flatMap(ModelCatalog::sherpaBuild)
                : Optional.empty();
        var unpacking = sherpa.map(build -> SherpaInstall.lock(layout.build(build))).orElse(null);
        if (unpacking != null) {
            unpacking.lock();
        }
        try {
            for (Wanted want : wanted) {
                if (want.build().isPresent()) {
                    Path archive = want.directory().resolve(want.file().fileName());
                    if (Files.exists(archive)) {
                        progress.update(1, "Unpacking " + want.file().fileName());
                        Archives.extract(archive, layout.build(want.build().get()));
                        Files.deleteIfExists(archive);
                    }
                }
            }
            if (sherpa.isPresent()) {
                // Unpacking the two wheels is not installing them. On Windows their libraries go beside the
                // programs, as pip would put them, or every program loads System32's older onnxruntime.dll and crashes.
                progress.update(1, "Installing the speech runtime's libraries...");
                SherpaInstall.Report report = SherpaInstall.prepare(sherpa.get(), layout.build(sherpa.get()));
                LOG.info("speech runtime after download: {}", report.detail());
                if (!report.ready()) {
                    throw new IOException("the speech runtime is incomplete after its download: " + report.detail());
                }
            }
        } finally {
            if (unpacking != null) {
                unpacking.unlock();
            }
        }
        progress.update(1, "Done.");
    }

    /**
     * Makes the platform's sherpa-onnx build ready to run, copying its libraries beside its programs where Windows
     * needs them (Issue #526). An install unpacked by an earlier Lumen, which left them apart, is repaired here in
     * place, from files it already has; nothing is downloaded.
     *
     * @return what was found and done
     * @throws IOException when a library does not match the wheel's record, or a file cannot be copied
     */
    public SherpaInstall.Report prepareSpeechRuntime() throws IOException {
        Optional<ModelCatalog.RuntimeBuild> sherpa = Platform.current().flatMap(ModelCatalog::sherpaBuild);
        if (sherpa.isEmpty()) {
            return new SherpaInstall.Report(SherpaInstall.State.MISSING, List.of(), "sherpa-onnx "
                    + ModelCatalog.SHERPA_VERSION + " publishes no build for this operating system and processor");
        }
        SherpaInstall.Report report = SherpaInstall.prepare(sherpa.get(), layout.build(sherpa.get()));
        if (report.state() == SherpaInstall.State.REPAIRED) {
            LOG.info("repaired the speech runtime: {}", report.detail());
        }
        return report;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The start is decided here, on the caller's thread, and run on the runtime's own: a {@link #stop()} called
     * after this returns cancels it however long it waits behind a download or a benchmark. A second start with the
     * same settings while this one is pending or loading is this one; a start with other settings replaces it.
     */
    @Override
    public CompletableFuture<Void> start(LumenSettings.Local settings) {
        Objects.requireNonNull(settings, "settings");
        synchronized (startLock) {
            if (pendingStart != null && !pendingStart.isDone() && settings.equals(pendingSettings)) {
                return pendingStart;
            }
            // Any earlier start that has not launched yet is superseded, as by a stop.
            long ticket = ++stops;
            CompletableFuture<Void> next = CompletableFuture.runAsync(() -> {
                try {
                    startServer(settings, ticket);
                } catch (IOException failed) {
                    throw new java.util.concurrent.CompletionException(failed);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new java.util.concurrent.CompletionException(interrupted);
                }
            }, work);
            pendingStart = next;
            pendingSettings = settings;
            return next;
        }
    }

    private void startServer(LumenSettings.Local settings, long ticket) throws IOException, InterruptedException {
        throwIfStopped(ticket);
        stopRunning();
        HardwareProfile machine = awaitScan(ticket);
        Recommendation advice = ModelCatalog.recommend(machine);
        Platform platform = machine.platform()
                .orElseThrow(() -> new IOException("llama.cpp publishes no build for this platform"));
        ModelCatalog.ModelEntry model = ModelCatalog.model(settings.model())
                .filter(entry -> entry.kind() == ModelCatalog.Kind.LANGUAGE)
                .orElseThrow(() -> new IOException("no local model named " + settings.model()));
        Choice choice = choose(settings, advice, platform, this::installed);
        Path weights = layout.model(model).resolve(model.weightsFile().orElseThrow());
        if (!Files.exists(weights)) {
            throw new IOException(model.name() + " is not downloaded yet");
        }
        ModelCatalog.CatalogFile weightsFile = model.file(model.weightsFile().orElseThrow()).orElseThrow();
        if (!verifiedBeforeStart(weightsFile, weights)) {
            throw new IOException(model.name() + "'s weights are damaged (their SHA-256 does not match the catalog's);"
                    + " download the model again");
        }
        throwIfStopped(ticket);
        ModelCatalog.RuntimeBuild build = choice.build();
        Path executable = layout.program(build, "llama-server");
        java.util.Map<String, String> environment = build.platform().libraryEnvironment(layout.libraries(build));
        List<String> notes = new ArrayList<>(choice.notes());
        endLeftoverServer(notes);
        int most = LlamaServerSupervisor.defaultThreads(machine.logicalCores());
        int threads = settings.threads() > 0 ? Math.min(settings.threads(), most) : most;
        if (settings.threads() > most) {
            notes.add("You set " + settings.threads() + " threads; at most " + most + " are used, leaving the game two"
                    + " of this machine's " + machine.logicalCores() + ".");
        }
        LlamaServerSupervisor.Offload offload = LlamaServerSupervisor.Offload.NONE;
        String device = "processor";
        if (build.accelerator() != ModelCatalog.Accelerator.CPU) {
            if (!choice.useGpu()) {
                offload = LlamaServerSupervisor.Offload.PROCESSOR;
            } else {
                List<LlamaStartup.Device> listed = LlamaServerSupervisor.listDevices(runner, executable, environment,
                        LIST_DEVICES_TIMEOUT);
                lastListed = listed;
                throwIfStopped(ticket);
                Optional<LlamaStartup.Device> chosen = resolveDevice(choice, listed, notes);
                offload = LlamaServerSupervisor.Offload.gpu(chosen.map(LlamaStartup.Device::id), choice.gpuLayers());
                device = chosen.map(d -> d.name() + " (" + d.id() + ")").orElse(listed.isEmpty() ? "no GPU device"
                        : "llama.cpp's choice");
            }
        }
        // The thread count is given at launch: setting it afterwards would load the model a second time.
        LlamaServerSupervisor.Config config = new LlamaServerSupervisor.Config(executable, weights, Optional.empty(),
                CONTEXT_TOKENS, threads, environment, LlamaServerSupervisor.DEFAULT_READY_TIMEOUT,
                LlamaServerSupervisor.DEFAULT_MAX_RESTARTS, offload);
        LlamaServerSupervisor started = new LlamaServerSupervisor(recording(executable), http, config);
        CancelToken token = new CancelToken();
        synchronized (startLock) {
            // A stop pressed while this start waited for the scan or the device list wins: nothing is launched.
            throwIfStopped(ticket);
            serving = token;
            server = started;
            lastBenchmark = "";
            launch = new Launch(model, build, choice.useGpu(), device, choice.gpuLayers(), notes);
        }
        started.start(token);
    }

    /** @return where the running {@code llama-server}'s process id and command are kept, for the next start */
    Path serverRecord() {
        return layout.llamaBin().resolve("llama-server.pid");
    }

    /**
     * @param executable the {@code llama-server} being launched
     * @return a runner that records each launch's process id, start time and command in {@link #serverRecord()}
     */
    private ProcessRunner recording(Path executable) {
        return spec -> {
            ProcessRunner.Running running = runner.start(spec);
            java.util.OptionalLong pid = running.pid();
            if (pid.isPresent()) {
                long started = processes.find(pid.getAsLong()).map(ProcessTable.Running::startMillis).orElse(-1L);
                try {
                    Files.createDirectories(serverRecord().getParent());
                    Files.writeString(serverRecord(), pid.getAsLong() + " " + started + " "
                            + executable.toAbsolutePath().normalize() + "\n", java.nio.charset.StandardCharsets.UTF_8);
                } catch (IOException unwritable) {
                    LOG.warn("could not record llama-server's process id: {}", unwritable.getMessage());
                }
            }
            return running;
        };
    }

    /**
     * Ends a {@code llama-server} an earlier game left running, which holds GPU memory and a port, so the next
     * {@code -ngl auto} would fit fewer layers. Only a process that is still the one recorded is ended: the same id,
     * the same start time where it was known, and an executable inside this runtime's own directory.
     *
     * @param notes told what was ended
     */
    private void endLeftoverServer(List<String> notes) {
        Path record = serverRecord();
        if (!Files.isRegularFile(record)) {
            return;
        }
        try {
            String[] fields = Files.readString(record, java.nio.charset.StandardCharsets.UTF_8).strip().split(" ", 3);
            if (fields.length == 3) {
                long pid = Long.parseLong(fields[0]);
                long started = Long.parseLong(fields[1]);
                Path command = Path.of(fields[2]).toAbsolutePath().normalize();
                Optional<ProcessTable.Running> found = processes.find(pid);
                boolean ours = command.startsWith(layout.root().toAbsolutePath().normalize())
                        && found.isPresent() && !found.get().command().isEmpty()
                        && Path.of(found.get().command()).toAbsolutePath().normalize().equals(command)
                        && (started < 0 || found.get().startMillis() < 0 || found.get().startMillis() == started);
                if (ours) {
                    processes.end(pid);
                    notes.add("Stopped a llama-server an earlier game left running (process " + pid + ").");
                    LOG.info("ended a leftover llama-server, process {} ({})", pid, command);
                }
            }
            Files.deleteIfExists(record);
        } catch (IOException | RuntimeException unreadable) {
            LOG.warn("could not read the llama-server record {}: {}", record, unreadable.getMessage());
        }
    }

    /** Waits for the scan, a quarter second at a time so a stop is noticed at once, and at most the scan's bound. */
    private HardwareProfile awaitScan(long ticket) throws InterruptedException {
        CompletableFuture<HardwareProfile> pending = hardwareScan();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SCAN_WAIT_SECONDS);
        while (System.nanoTime() - deadline < 0) {
            throwIfStopped(ticket);
            try {
                return pending.get(250, TimeUnit.MILLISECONDS);
            } catch (TimeoutException notYet) {
                // Look at the stop counter again.
            } catch (ExecutionException failed) {
                return hardware;
            }
        }
        return hardware;
    }

    private void throwIfStopped(long ticket) {
        synchronized (startLock) {
            if (stops != ticket) {
                throw new CancelToken.CancelledException();
            }
        }
    }

    /**
     * Stops the server, and a start that has not launched it yet: a start waiting for the graphics scan or for
     * {@code llama-server --list-devices} launches nothing once this has been called.
     */
    @Override
    public void stop() {
        synchronized (startLock) {
            stops++;
        }
        stopRunning();
    }

    /** Stops the running server, if there is one, without touching a start that has not launched yet. */
    private void stopRunning() {
        CancelToken token;
        LlamaServerSupervisor running;
        synchronized (startLock) {
            token = serving;
            running = server;
            server = null;
        }
        token.cancel();
        if (running != null) {
            running.stop();
            try {
                Files.deleteIfExists(serverRecord());
            } catch (IOException unremovable) {
                LOG.warn("could not remove the llama-server record: {}", unremovable.getMessage());
            }
        }
    }

    @Override
    public String status() {
        LlamaServerSupervisor running = server;
        if (running == null) {
            return "stopped";
        }
        RunState state = runState();
        StringBuilder line = new StringBuilder(state.state());
        if (!state.backend().isEmpty()) {
            line.append(", ").append(state.backend());
        }
        if (!state.offload().isEmpty()) {
            line.append(": ").append(state.offload());
        }
        line.append(", ").append(running.threads()).append(" threads");
        if (!state.speed().isEmpty()) {
            line.append(", ").append(state.speed());
        }
        if (!state.problem().isEmpty()) {
            line.append(" (").append(state.problem()).append(')');
        }
        return line.toString();
    }

    @Override
    public RunState runState() {
        LlamaServerSupervisor running = server;
        Launch launched = launch;
        if (running == null || launched == null) {
            return new RunState("stopped", "", "", "", "", -1, -1, lastBenchmark, "");
        }
        String state = running.state().name().toLowerCase(Locale.ROOT);
        Optional<LlamaStartup> said = running.startup();
        String model = launched.model().name() + said.flatMap(LlamaStartup::modelName).map(n -> " (" + n + ")")
                .orElse("");
        String backend = switch (launched.build().accelerator()) {
            case CPU -> "processor build";
            case VULKAN -> launched.gpuRequested() ? "Vulkan" : "Vulkan build on the processor";
            case METAL -> launched.gpuRequested() ? "Metal" : "Metal build on the processor";
        };
        List<String> problems = new ArrayList<>(launched.notes());
        String offload = "";
        String device = launched.device();
        int onGpu = -1;
        int layers = -1;
        if (said.isPresent()) {
            LlamaStartup startup = said.get();
            offload = startup.offloadLine();
            device = startup.deviceNames();
            onGpu = startup.gpuLayers();
            layers = startup.totalLayers().orElse(-1);
            if (launched.gpuRequested()) {
                startup.shortfall(launched.gpuLayers()).ifPresent(problems::add);
            }
        }
        if (!running.lastFailure().isEmpty()) {
            problems.add(running.lastFailure());
        }
        return new RunState(state, model, backend, device, offload, onGpu, layers, lastBenchmark,
                String.join("; ", problems));
    }

    @Override
    public Optional<URI> endpoint() {
        LlamaServerSupervisor running = server;
        return running == null || running.state() != LlamaServerSupervisor.State.READY ? Optional.empty()
                : running.endpoint();
    }

    @Override
    public Optional<String> apiKey() {
        LlamaServerSupervisor running = server;
        return running == null ? Optional.empty() : running.apiKey();
    }

    @Override
    public CompletableFuture<String> benchmark() {
        return CompletableFuture.supplyAsync(() -> {
            URI at = endpoint().orElseThrow(() -> new IllegalStateException("the local model is not running"));
            try {
                Benchmark.Result result = Benchmark.run(http, at, apiKey(), Duration.ofSeconds(120),
                        new CancelToken());
                lastBenchmark = result.summary();
                return lastBenchmark;
            } catch (IOException failed) {
                throw new java.util.concurrent.CompletionException(failed);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CompletionException(interrupted);
            }
        }, work);
    }

    /**
     * @return where the speech runtime and models are, for the voice service, with the step that makes the runtime
     *     ready to run ({@link #prepareSpeechRuntime}), which the voice service takes before its first program
     */
    public Optional<LocalVoice.Paths> voicePaths() {
        Optional<ModelCatalog.RuntimeBuild> sherpa = Platform.current().flatMap(ModelCatalog::sherpaBuild);
        if (sherpa.isEmpty()) {
            return Optional.empty();
        }
        ModelCatalog.RuntimeBuild build = sherpa.get();
        return Optional.of(new LocalVoice.Paths(layout.program(build, "sherpa-onnx-offline"),
                layout.program(build, "sherpa-onnx-offline-tts"), layout.program(build, "sherpa-onnx-keyword-spotter"),
                layout.program(build, "sherpa-onnx-version"), layout.libraries(build),
                layout.model(ModelCatalog.KOKORO), layout.model(ModelCatalog.MOONSHINE),
                layout.model(ModelCatalog.KWS_GIGASPEECH), layout.cache(), new LocalVoice.Preparation() {
                    @Override
                    public String prepare() throws IOException {
                        return prepareSpeechRuntime().detail();
                    }

                    @Override
                    public java.util.concurrent.locks.Lock lock() {
                        return SherpaInstall.lock(layout.build(build));
                    }
                }));
    }

    /** Stops the server; the game is closing. */
    public void shutdown() {
        stop();
        work.shutdownNow();
        scanner.shutdownNow();
        verifier.shutdownNow();
    }

    // ------------------------------------------------------------------------------------------------------------
    // The backend decision
    // ------------------------------------------------------------------------------------------------------------

    /**
     * What a start runs.
     *
     * @param build the {@code llama-server} build
     * @param useGpu whether its GPU backend is used (always false for the processor build)
     * @param deviceName the GPU asked for by its driver's name, empty for llama.cpp's choice
     * @param deviceChosenByPlayer whether the player named it, so a missing device fails the start rather than falling
     *     back
     * @param gpuLayers the layers for {@code -ngl}, empty for {@code auto}
     * @param notes why the build differs from what was asked, one sentence each
     */
    public record Choice(ModelCatalog.RuntimeBuild build, boolean useGpu, Optional<String> deviceName,
            boolean deviceChosenByPlayer, OptionalInt gpuLayers, List<String> notes) {

        public Choice {
            Objects.requireNonNull(build, "build");
            Objects.requireNonNull(deviceName, "deviceName");
            Objects.requireNonNull(gpuLayers, "gpuLayers");
            notes = List.copyOf(notes);
        }
    }

    /** What the last start ran, for the status. */
    private record Launch(ModelCatalog.ModelEntry model, ModelCatalog.RuntimeBuild build, boolean gpuRequested,
            String device, OptionalInt gpuLayers, List<String> notes) {
    }

    /**
     * @param backend the player's setting
     * @param advice the recommendation
     * @return the accelerator a start would want for it, empty when there is no build at all
     */
    public static Optional<ModelCatalog.Accelerator> wantedAccelerator(LumenSettings.Backend backend,
            Recommendation advice) {
        return switch (backend) {
            case AUTO -> advice.build().map(ModelCatalog.RuntimeBuild::accelerator);
            case CPU -> advice.build().map(build -> ModelCatalog.llamaBuild(build.platform(),
                    ModelCatalog.Accelerator.CPU).isPresent() ? ModelCatalog.Accelerator.CPU : build.accelerator());
            case VULKAN -> Optional.of(ModelCatalog.Accelerator.VULKAN);
            case METAL -> Optional.of(ModelCatalog.Accelerator.METAL);
        };
    }

    /**
     * Decides which installed build a start runs and where its layers go, honouring the player's backend: AUTO runs the
     * recommendation's build (or, while that is not downloaded, an installed one, with a note saying so); CPU runs the
     * processor build, or a GPU build kept off the GPU; VULKAN and METAL run that build or fail with what to download.
     *
     * @param settings the player's local settings
     * @param advice the recommendation for this machine
     * @param platform the platform
     * @param installed which builds are installed
     * @return the choice
     * @throws IOException when the backend asked for cannot run here, or nothing is installed
     */
    public static Choice choose(LumenSettings.Local settings, Recommendation advice, Platform platform,
            java.util.function.Predicate<ModelCatalog.RuntimeBuild> installed) throws IOException {
        OptionalInt layers = settings.gpuLayers() == LumenSettings.Local.AUTO_LAYERS ? OptionalInt.empty()
                : OptionalInt.of(settings.gpuLayers());
        Optional<String> named = settings.device().isEmpty() ? Optional.empty() : Optional.of(settings.device());
        Optional<ModelCatalog.RuntimeBuild> cpu = ModelCatalog.llamaBuild(platform, ModelCatalog.Accelerator.CPU)
                .filter(installed);
        Optional<ModelCatalog.RuntimeBuild> vulkan = ModelCatalog.llamaBuild(platform,
                ModelCatalog.Accelerator.VULKAN).filter(installed);
        Optional<ModelCatalog.RuntimeBuild> metal = ModelCatalog.llamaBuild(platform, ModelCatalog.Accelerator.METAL)
                .filter(installed);
        Optional<ModelCatalog.RuntimeBuild> gpuBuild = vulkan.or(() -> metal);
        switch (settings.backend()) {
            case CPU -> {
                if (cpu.isPresent()) {
                    return new Choice(cpu.get(), false, Optional.empty(), false, OptionalInt.empty(), List.of());
                }
                if (gpuBuild.isPresent()) {
                    return new Choice(gpuBuild.get(), false, Optional.empty(), false, OptionalInt.empty(),
                            List.of("The processor build is not downloaded, so the " + label(gpuBuild.get())
                                    + " build runs with no layer on a GPU (--device none)."));
                }
                throw new IOException("the llama-server runtime is not installed; download it first");
            }
            case VULKAN, METAL -> {
                ModelCatalog.Accelerator wanted = settings.backend() == LumenSettings.Backend.VULKAN
                        ? ModelCatalog.Accelerator.VULKAN : ModelCatalog.Accelerator.METAL;
                if (ModelCatalog.llamaBuild(platform, wanted).isEmpty()) {
                    throw new IOException("llama.cpp " + ModelCatalog.LLAMA_RELEASE + " publishes no "
                            + label(wanted) + " build for " + platform.id() + "; choose Automatic or CPU");
                }
                Optional<ModelCatalog.RuntimeBuild> build = wanted == ModelCatalog.Accelerator.VULKAN ? vulkan : metal;
                if (build.isEmpty()) {
                    throw new IOException("the " + label(wanted) + " runtime is not downloaded; download it first"
                            + " (plan " + runtimePlanId(wanted) + ")");
                }
                if (wanted == ModelCatalog.Accelerator.METAL) {
                    // Metal has one GPU, which llama.cpp names after the chip: there is no device to choose.
                    return new Choice(build.get(), true, Optional.empty(), false, layers, named.isEmpty() ? List.of()
                            : List.of("Metal uses this Mac's one GPU, so the device setting is not used."));
                }
                return new Choice(build.get(), true, named.or(() -> advisedDevice(advice)), named.isPresent(), layers,
                        List.of());
            }
            default -> {
                Optional<ModelCatalog.Accelerator> wanted = advice.build().map(ModelCatalog.RuntimeBuild::accelerator);
                Optional<ModelCatalog.RuntimeBuild> recommended = wanted.flatMap(w -> ModelCatalog.llamaBuild(platform,
                        w)).filter(installed);
                // Automatic with a GPU or layer count set, on a machine where the recommendation is the processor: the
                // settings are not dropped silently.
                List<String> ignored = advice.gpu().isEmpty() && (named.isPresent() || layers.isPresent())
                        ? List.of("Automatic runs this machine on the processor, so the GPU and layer count you set"
                                + " are not used; choose Vulkan to use them.") : List.of();
                if (recommended.isPresent()) {
                    boolean gpu = advice.gpu().isPresent();
                    if (!gpu && recommended.get().accelerator() != ModelCatalog.Accelerator.CPU) {
                        return new Choice(recommended.get(), false, Optional.empty(), false, OptionalInt.empty(),
                                ignored);
                    }
                    boolean onMetal = recommended.get().accelerator() == ModelCatalog.Accelerator.METAL;
                    Optional<String> device = onMetal ? Optional.<String>empty()
                            : named.or(() -> advisedDevice(advice));
                    return new Choice(recommended.get(), gpu, gpu ? device : Optional.empty(),
                            gpu && !onMetal && named.isPresent(), gpu ? layers : OptionalInt.empty(), ignored);
                }
                String missing = wanted.map(w -> "The recommended " + label(w) + " build is not downloaded (plan "
                        + runtimePlanId(w) + "), so ").orElse("");
                if (advice.gpu().isPresent() && gpuBuild.isPresent()) {
                    boolean onMetal = gpuBuild.get().accelerator() == ModelCatalog.Accelerator.METAL;
                    Optional<String> device = onMetal ? Optional.<String>empty()
                            : named.or(() -> advisedDevice(advice));
                    return new Choice(gpuBuild.get(), true, device, !onMetal && named.isPresent(), layers, List.of());
                }
                if (cpu.isPresent()) {
                    List<String> notes = new ArrayList<>(ignored);
                    if (!missing.isEmpty()) {
                        notes.add(missing + "the processor build runs.");
                    }
                    return new Choice(cpu.get(), false, Optional.empty(), false, OptionalInt.empty(), notes);
                }
                if (gpuBuild.isPresent()) {
                    return new Choice(gpuBuild.get(), false, Optional.empty(), false, OptionalInt.empty(),
                            List.of(missing + "the " + label(gpuBuild.get()) + " build runs on the processor"
                                    + " (--device none), as no GPU here is recommended."));
                }
                throw new IOException("the llama-server runtime is not installed; download it first");
            }
        }
    }

    /**
     * Finds the asked-for GPU among the devices {@code llama-server} lists:
     * <ol>
     *   <li>by its id, such as {@code Vulkan1}, which tells identical cards apart. Given as
     *       {@code Vulkan1 (NVIDIA GeForce RTX 4070)}, as {@link #devices()} offers two identical cards, the card at
     *       that id must still be the one named: after a card is changed or the devices are numbered differently, the
     *       name decides, by the rules below, so the model never runs on another GPU without a word;</li>
     *   <li>by the driver's name, ignoring case and trademark marks; of two identical cards the one with the most
     *       memory free is taken, as the recommendation chose by free memory;</li>
     *   <li>only for a name the recommendation gave, and only when it is the one device that fits, by a name that
     *       contains the other. A name the player chose is never matched loosely: a missing "RTX 3080 Ti" must not
     *       become a present "RTX 3080".</li>
     * </ol>
     *
     * @param choice the choice
     * @param listed what {@code llama-server --list-devices} printed
     * @param notes told when the recommendation's GPU is not listed and llama.cpp chooses instead
     * @return the device to pass to {@code --device}, empty for llama.cpp's own choice
     * @throws IOException when the player named a GPU that is not listed
     */
    public static Optional<LlamaStartup.Device> resolveDevice(Choice choice, List<LlamaStartup.Device> listed,
            List<String> notes) throws IOException {
        if (choice.deviceName().isEmpty()) {
            return Optional.empty();
        }
        String asked = choice.deviceName().get().strip();
        java.util.regex.Matcher byId = DEVICE_ID.matcher(asked);
        if (byId.matches()) {
            Optional<String> named = byId.group(2) == null ? Optional.empty() : Optional.of(byId.group(2).strip()
                    .replaceAll("^\\(|\\)$", "").strip());
            Optional<LlamaStartup.Device> found = listed.stream().filter(d -> d.id().equalsIgnoreCase(byId.group(1)))
                    .filter(d -> named.isEmpty() || normalise(d.name()).equals(normalise(named.get()))).findFirst();
            if (found.isPresent()) {
                return found;
            }
            if (named.isPresent()) {
                // That id is now another card, or none: the name is what the player chose.
                asked = named.get();
            }
        }
        String wanted = normalise(asked);
        Optional<LlamaStartup.Device> exact = listed.stream().filter(d -> normalise(d.name()).equals(wanted))
                .max(java.util.Comparator.comparingLong(LlamaStartup.Device::freeMiB));
        if (exact.isPresent()) {
            return exact;
        }
        if (!choice.deviceChosenByPlayer() && !wanted.isEmpty()) {
            List<LlamaStartup.Device> loose = listed.stream().filter(d -> normalise(d.name()).contains(wanted)
                    || wanted.contains(normalise(d.name()))).toList();
            if (loose.size() == 1) {
                return Optional.of(loose.get(0));
            }
        }
        String devices = listed.isEmpty() ? "none" : String.join(", ", listed.stream()
                .map(d -> d.name() + " (" + d.id() + ")").toList());
        if (choice.deviceChosenByPlayer()) {
            throw new IOException("the GPU you chose, " + choice.deviceName().get() + ", is not one llama-server can"
                    + " use now (it lists: " + devices + "); choose another device or Automatic");
        }
        notes.add("llama-server does not list the " + choice.deviceName().get() + " (it lists: " + devices
                + "), so it chooses the device itself.");
        return Optional.empty();
    }

    /** A device asked for by {@code llama-server}'s id, with or without its name after it in brackets. */
    private static final java.util.regex.Pattern DEVICE_ID = java.util.regex.Pattern.compile(
            "([A-Za-z]+\\d+)(\\s*\\(.*\\))?");

    /**
     * @param advice the recommendation
     * @return the name of the GPU it plans onto, when {@code llama-server} could list it by that name
     */
    private static Optional<String> advisedDevice(Recommendation advice) {
        return advice.gpu().map(Recommendation.GpuPlan::gpu).filter(HardwareProfile.Gpu::deviceNamed)
                .map(HardwareProfile.Gpu::name);
    }

    private static String normalise(String name) {
        return name.toLowerCase(Locale.ROOT).replace("(tm)", "").replace("(r)", "").replaceAll("[^a-z0-9]", "");
    }

    private static String label(ModelCatalog.RuntimeBuild build) {
        return label(build.accelerator());
    }

    private static String label(ModelCatalog.Accelerator accelerator) {
        return switch (accelerator) {
            case CPU -> "processor";
            case VULKAN -> "Vulkan";
            case METAL -> "Metal";
        };
    }

    // ------------------------------------------------------------------------------------------------------------
    // Plans
    // ------------------------------------------------------------------------------------------------------------

    /** One file a plan wants, where it goes, and the runtime build it unpacks into, if it is an archive. */
    private record Wanted(ModelCatalog.CatalogFile file, Path directory, Optional<ModelCatalog.RuntimeBuild> build) {
    }

    private List<Wanted> plannedFiles(String id, Recommendation advice) {
        List<Wanted> wanted = new ArrayList<>();
        Optional<Platform> platform = Platform.current();
        if (id.equals(SPEECH)) {
            platform.flatMap(ModelCatalog::sherpaBuild).ifPresent(build -> addBuild(wanted, build));
            ModelCatalog.KOKORO.files().forEach(file -> wanted.add(new Wanted(file, layout.model(ModelCatalog.KOKORO),
                    Optional.empty())));
            ModelCatalog.MOONSHINE.files().forEach(file -> wanted.add(new Wanted(file,
                    layout.model(ModelCatalog.MOONSHINE), Optional.empty())));
            return wanted;
        }
        if (id.equals(WAKE)) {
            platform.flatMap(ModelCatalog::sherpaBuild).ifPresent(build -> addBuild(wanted, build));
            for (ModelCatalog.ModelEntry model : List.of(ModelCatalog.MOONSHINE, ModelCatalog.KWS_GIGASPEECH)) {
                model.files().forEach(file -> wanted.add(new Wanted(file, layout.model(model), Optional.empty())));
            }
            return wanted;
        }
        if (id.startsWith(RUNTIME_PLAN_PREFIX)) {
            for (ModelCatalog.Accelerator accelerator : ModelCatalog.Accelerator.values()) {
                if (id.equals(runtimePlanId(accelerator))) {
                    platform.flatMap(p -> ModelCatalog.llamaBuild(p, accelerator))
                            .ifPresent(build -> addBuild(wanted, build));
                }
            }
            return wanted;
        }
        Optional<ModelCatalog.RuntimeBuild> llama = advice.build()
                .or(() -> platform.flatMap(p -> ModelCatalog.llamaBuild(p, ModelCatalog.Accelerator.CPU)));
        llama.ifPresent(build -> addBuild(wanted, build));
        // Only the weights: the projector is never loaded (see the class comment), so it is not downloaded either.
        ModelCatalog.model(id).filter(model -> model.kind() == ModelCatalog.Kind.LANGUAGE)
                .ifPresent(model -> model.file(model.weightsFile().orElseThrow())
                        .ifPresent(file -> wanted.add(new Wanted(file, layout.model(model), Optional.empty()))));
        return wanted;
    }

    private void addBuild(List<Wanted> wanted, ModelCatalog.RuntimeBuild build) {
        if (!installed(build)) {
            build.archives().forEach(archive -> wanted.add(new Wanted(archive, layout.cache(), Optional.of(build))));
        }
    }

    private boolean installed(ModelCatalog.RuntimeBuild build) {
        // A sherpa-onnx build counts as installed when its programs are there and its libraries are either beside them
        // or in the core wheel's folder, from where prepareSpeechRuntime puts them beside them without a download.
        if (build.component().equals("sherpa-onnx")) {
            return SherpaInstall.installed(build, layout.build(build));
        }
        return build.programs().keySet().stream()
                .allMatch(program -> Files.isRegularFile(layout.program(build, program)));
    }

    /**
     * Whether a planned file is here, without hashing on the caller's thread (the screen's): its size and its
     * {@code .verified} record, or a verdict already made of it at its size and modification time. A file of the
     * right size with neither counts as here while it is hashed on the verifier's thread; if it fails, the next plan
     * shows it missing.
     */
    private boolean present(Wanted wanted) {
        Path target = wanted.directory().resolve(wanted.file().fileName());
        switch (Downloader.presence(wanted.file(), target)) {
            case MISSING:
                return false;
            case VERIFIED:
                return true;
            default:
                break;
        }
        Optional<Boolean> known = verdict(target);
        if (known.isPresent()) {
            return known.get();
        }
        if (verifying.add(target)) {
            try {
                verifier.execute(() -> {
                    try {
                        remember(target, Downloader.verify(wanted.file(), target, CancelToken.NONE));
                    } catch (IOException | RuntimeException unreadable) {
                        remember(target, false);
                    } finally {
                        verifying.remove(target);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException shutDown) {
                verifying.remove(target);
            }
        }
        return true;
    }

    /** Checks a model's weights before a start loads them; hashes only when no record or verdict says. */
    private boolean verifiedBeforeStart(ModelCatalog.CatalogFile file, Path target) throws IOException {
        if (Downloader.presence(file, target) == Downloader.Presence.VERIFIED) {
            return true;
        }
        Optional<Boolean> known = verdict(target);
        if (known.isPresent()) {
            return known.get();
        }
        boolean matches = Downloader.verify(file, target, CancelToken.NONE);
        remember(target, matches);
        return matches;
    }

    private Optional<Boolean> verdict(Path target) {
        Verdict known = verdicts.get(target);
        try {
            if (known != null && Files.size(target) == known.size()
                    && Files.getLastModifiedTime(target).toMillis() == known.modified()) {
                return Optional.of(known.matches());
            }
        } catch (IOException | RuntimeException unreadable) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private void remember(Path target, boolean matches) {
        try {
            verdicts.put(target, new Verdict(Files.size(target), Files.getLastModifiedTime(target).toMillis(),
                    matches));
        } catch (IOException | RuntimeException gone) {
            verdicts.remove(target);
        }
    }

    private long missing(List<Wanted> wanted) {
        return wanted.stream().filter(file -> !present(file)).mapToLong(file -> file.file().sizeBytes()).sum();
    }

    private static List<Downloader.Wanted> toDownloader(List<Wanted> wanted) {
        List<Downloader.Wanted> files = new ArrayList<>();
        wanted.forEach(want -> files.add(new Downloader.Wanted(want.file(), want.directory())));
        return files;
    }
}
