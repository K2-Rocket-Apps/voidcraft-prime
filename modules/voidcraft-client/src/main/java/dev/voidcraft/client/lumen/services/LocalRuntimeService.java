package dev.voidcraft.client.lumen.services;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.runtime.Archives;
import dev.voidcraft.client.lumen.runtime.Benchmark;
import dev.voidcraft.client.lumen.runtime.DownloadPlan;
import dev.voidcraft.client.lumen.runtime.Downloader;
import dev.voidcraft.client.lumen.runtime.HardwareProfile;
import dev.voidcraft.client.lumen.runtime.HttpTransport;
import dev.voidcraft.client.lumen.runtime.LlamaServerSupervisor;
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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The local model runtime on the player's machine (ADR-0136 D10): what this machine can run, the exact files a model
 * needs, their approved download and installation, and {@code llama-server} running outside the game.
 *
 * <p><b>Two kinds of download.</b> A language model needs its {@code llama-server} build and its weights; speech
 * ({@link #SPEECH}) needs sherpa-onnx's programs and the Kokoro and Moonshine models; the wake word ({@link #WAKE})
 * needs the keyword-spotting model, the same programs and Moonshine. Each is planned, shown to the
 * player file by file, and fetched only after the player approves exactly the files they were shown. Archives are
 * verified, unpacked into the runtime directory and then deleted.
 *
 * <p><b>Cheap to show.</b> Planning for the screen looks only at whether a file is there at its published size;
 * downloading re-plans with full SHA-256 checks and refuses if anything would be fetched that the player was not shown.
 */
public final class LocalRuntimeService implements LumenServices.LocalRuntime {

    /** The plan id for the speech runtime and its models. */
    public static final String SPEECH = "speech";

    /**
     * The plan id for the wake word (Issue #522, ADR-0139): the keyword-spotting model, with sherpa-onnx's programs and
     * the Moonshine recognizer the wake word hands its words to, when either is not already here.
     */
    public static final String WAKE = "wake";

    /** The context the local model runs with, in tokens. */
    public static final int CONTEXT_TOKENS = 8_192;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen/voice");

    private final RuntimeLayout layout;
    private final ProcessRunner runner;
    private final HttpTransport http;
    private final ExecutorService work;
    private final HardwareProfile hardware;
    private volatile LlamaServerSupervisor server;
    private volatile CancelToken serving = new CancelToken();
    private volatile String lastBenchmark = "";

    /**
     * @param gameDir the game directory
     * @param runner starts the runtime's programs
     * @param http the download and health-check transport
     */
    public LocalRuntimeService(Path gameDir, ProcessRunner runner, HttpTransport http) {
        this.layout = RuntimeLayout.under(Objects.requireNonNull(gameDir, "gameDir"));
        this.runner = Objects.requireNonNull(runner, "runner");
        this.http = Objects.requireNonNull(http, "http");
        this.work = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "voidcraft-lumen-runtime");
            thread.setDaemon(true);
            return thread;
        });
        this.hardware = HardwareProfile.probe(gameDir);
    }

    /** @return where everything lives */
    public RuntimeLayout layout() {
        return layout;
    }

    @Override
    public String hardware() {
        return hardware.summary();
    }

    @Override
    public List<Model> models() {
        Recommendation advice = ModelCatalog.recommend(hardware);
        List<Model> models = new ArrayList<>();
        for (ModelCatalog.ModelEntry entry : ModelCatalog.languageModels()) {
            long missing = missing(plannedFiles(entry.id()));
            boolean recommended = advice.model().filter(model -> model.id().equals(entry.id())).isPresent();
            models.add(new Model(entry.id(), entry.name(), missing, entry.audioInput(), recommended));
        }
        return models;
    }

    @Override
    public List<PlannedFile> plan(String modelId) {
        List<PlannedFile> plan = new ArrayList<>();
        for (Wanted wanted : plannedFiles(modelId)) {
            if (!presentBySize(wanted)) {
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
        List<Wanted> wanted = plannedFiles(modelId);
        Downloader downloader = new Downloader(http);
        progress.update(0, "Checking what is already here...");
        DownloadPlan plan = downloader.plan(toDownloader(wanted), cancel);
        Set<String> shown = new LinkedHashSet<>();
        approved.forEach(file -> shown.add(file.name()));
        for (DownloadPlan.Item item : plan.toFetch()) {
            if (!shown.contains(item.file().fileName())) {
                throw new IOException(item.file().fileName() + " would be downloaded but was not in the plan you"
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
        if (modelId.equals(SPEECH) || modelId.equals(WAKE)) {
            // Issue #526: unpacking the two wheels is not installing them. On Windows their libraries go beside the
            // programs, as pip would put them, or every program loads System32's older onnxruntime.dll and crashes.
            Optional<ModelCatalog.RuntimeBuild> sherpa = Platform.current().flatMap(ModelCatalog::sherpaBuild);
            if (sherpa.isPresent()) {
                progress.update(1, "Installing the speech runtime's libraries...");
                SherpaInstall.Report report = SherpaInstall.prepare(sherpa.get(), layout.build(sherpa.get()));
                LOG.info("speech runtime after download: {}", report.detail());
                if (!report.ready()) {
                    throw new IOException("the speech runtime is incomplete after its download: " + report.detail());
                }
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

    @Override
    public CompletableFuture<Void> start(LumenSettings.Local settings) {
        return CompletableFuture.runAsync(() -> {
            try {
                startServer(settings);
            } catch (IOException failed) {
                throw new java.util.concurrent.CompletionException(failed);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CompletionException(interrupted);
            }
        }, work);
    }

    private void startServer(LumenSettings.Local settings) throws IOException, InterruptedException {
        stop();
        ModelCatalog.ModelEntry model = ModelCatalog.model(settings.model())
                .orElseThrow(() -> new IOException("no local model named " + settings.model()));
        ModelCatalog.RuntimeBuild build = installedLlama()
                .orElseThrow(() -> new IOException("the llama-server runtime is not installed; download it first"));
        Path weights = layout.model(model).resolve(model.weightsFile().orElseThrow());
        if (!Files.exists(weights)) {
            throw new IOException(model.name() + " is not downloaded yet");
        }
        Optional<Path> projector = model.projectorFile().map(file -> layout.model(model).resolve(file))
                .filter(Files::exists);
        Platform platform = build.platform();
        LlamaServerSupervisor.Config config = LlamaServerSupervisor.Config.of(layout.program(build, "llama-server"),
                weights, projector, CONTEXT_TOKENS, hardware.logicalCores())
                .withEnvironment(platform.libraryEnvironment(layout.libraries(build)));
        LlamaServerSupervisor started = new LlamaServerSupervisor(runner, http, config);
        CancelToken token = new CancelToken();
        serving = token;
        server = started;
        started.start(token);
        if (settings.threads() > 0) {
            started.limitThreads(settings.threads());
        }
    }

    @Override
    public void stop() {
        serving.cancel();
        LlamaServerSupervisor running = server;
        server = null;
        if (running != null) {
            running.stop();
        }
    }

    @Override
    public String status() {
        LlamaServerSupervisor running = server;
        if (running == null) {
            return "stopped";
        }
        String state = running.state().name().toLowerCase(java.util.Locale.ROOT) + ", " + running.threads()
                + " threads" + (lastBenchmark.isEmpty() ? "" : ", " + lastBenchmark);
        return running.lastFailure().isEmpty() ? state : state + " (" + running.lastFailure() + ")";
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
                layout.program(build, "sherpa-onnx-version"), layout.libraries(build), layout.model(ModelCatalog.KOKORO),
                layout.model(ModelCatalog.MOONSHINE), layout.model(ModelCatalog.KWS_GIGASPEECH), layout.cache(),
                () -> prepareSpeechRuntime().detail()));
    }

    /** Stops the server; the game is closing. */
    public void shutdown() {
        stop();
        work.shutdownNow();
    }

    /** One file a plan wants, where it goes, and the runtime build it unpacks into, if it is an archive. */
    private record Wanted(ModelCatalog.CatalogFile file, Path directory, Optional<ModelCatalog.RuntimeBuild> build) {
    }

    private List<Wanted> plannedFiles(String id) {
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
        Recommendation advice = ModelCatalog.recommend(hardware);
        Optional<ModelCatalog.RuntimeBuild> llama = advice.build()
                .or(() -> platform.flatMap(p -> ModelCatalog.llamaBuild(p, ModelCatalog.Accelerator.CPU)));
        llama.ifPresent(build -> addBuild(wanted, build));
        ModelCatalog.model(id).ifPresent(model -> model.files().forEach(file -> wanted.add(new Wanted(file,
                layout.model(model), Optional.empty()))));
        return wanted;
    }

    private void addBuild(List<Wanted> wanted, ModelCatalog.RuntimeBuild build) {
        // A sherpa-onnx build counts as installed when its programs are there and its libraries are either beside them
        // or in the core wheel's folder, from where prepareSpeechRuntime puts them beside them without a download.
        boolean installed = build.component().equals("sherpa-onnx")
                ? SherpaInstall.installed(build, layout.build(build))
                : build.programs().keySet().stream()
                        .allMatch(program -> Files.isRegularFile(layout.program(build, program)));
        if (!installed) {
            build.archives().forEach(archive -> wanted.add(new Wanted(archive, layout.cache(), Optional.of(build))));
        }
    }

    private Optional<ModelCatalog.RuntimeBuild> installedLlama() {
        return Platform.current().stream().flatMap(platform -> ModelCatalog.llamaBuilds(platform).stream())
                .filter(build -> Files.isRegularFile(layout.program(build, "llama-server"))).findFirst();
    }

    private boolean presentBySize(Wanted wanted) {
        Path target = wanted.directory().resolve(wanted.file().fileName());
        try {
            return Files.isRegularFile(target) && Files.size(target) == wanted.file().sizeBytes();
        } catch (IOException unreadable) {
            return false;
        }
    }

    private long missing(List<Wanted> wanted) {
        return wanted.stream().filter(file -> !presentBySize(file)).mapToLong(file -> file.file().sizeBytes()).sum();
    }

    private static List<Downloader.Wanted> toDownloader(List<Wanted> wanted) {
        List<Downloader.Wanted> files = new ArrayList<>();
        wanted.forEach(want -> files.add(new Downloader.Wanted(want.file(), want.directory())));
        return files;
    }
}
