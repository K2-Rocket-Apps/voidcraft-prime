package dev.voidcraft.client.lumen.runtime;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/**
 * Runs llama.cpp's {@code llama-server} as a child process on loopback, outside the game's JVM (ADR-0136 D10), so a
 * native crash ends a helper and never the game, and nothing native is loaded into Minecraft.
 *
 * <p>{@link #start} picks a free loopback port, starts the server with
 * {@code --host 127.0.0.1 --port N --jinja -m <gguf> [--mmproj <file>] -c <ctx> -t <threads> --parallel 1 --no-webui
 * --offline --prio -1 -lv 4 [--device <dev>] [-ngl <layers>]} (every flag checked against b11840's own {@code --help}:
 * {@code --jinja} turns on the template engine tool calls need, {@code --parallel 1} keeps one conversation's context
 * instead of splitting it among slots, {@code --no-webui} serves no browser interface, {@code -lv 4} is the verbosity
 * at which b11840 says which device it put the model on, and {@code --device} and {@code -ngl} are the
 * {@link Offload}), and polls {@code GET /health}, which answers 503 while the model loads and 200 once it is ready.
 * {@link #endpoint()} is then the base of the OpenAI-compatible API, and {@link #startup()} what the server said, as it
 * started, about where the model went.
 *
 * <p>After that a daemon thread watches the process. A crash is restarted after a back-off that doubles from 1 s to at
 * most 30 s, at most {@link Config#maxRestarts()} times in a row (a server that stayed up five minutes has its count
 * reset), and then the supervisor gives up as {@link State#FAILED} with the crash's last standard error kept, bounded,
 * in {@link #lastFailure()}. The server is stopped when the caller's {@link CancelToken} is cancelled, when
 * {@link #stop()} is called, and when the JVM shuts down.
 *
 * <p><b>The frame-time guard.</b> By default the server gets the machine's logical processors less two, at least one,
 * so the game's render and server threads keep cores of their own. {@link #limitThreads} lowers that (and can restore
 * it); because {@code -t} is read only at launch, a change restarts the server, which is not counted as a crash.
 *
 * <p>The port is chosen afresh at every launch, so a caller reads {@link #endpoint()} for each request rather than
 * keeping it.
 */
public final class LlamaServerSupervisor implements AutoCloseable {

    /** How long a model may take to load before the start is abandoned: a 7 GB model off a hard disk takes minutes. */
    public static final Duration DEFAULT_READY_TIMEOUT = Duration.ofMinutes(5);

    /** Crashes restarted in a row before giving up. */
    public static final int DEFAULT_MAX_RESTARTS = 5;

    static final long POLL_MILLIS = 250;
    static final long MONITOR_MILLIS = 500;
    static final long BACKOFF_BASE_MILLIS = 1_000;
    static final long BACKOFF_CAP_MILLIS = 30_000;
    static final long STABLE_NANOS = Duration.ofMinutes(5).toNanos();
    static final int FAILURE_TAIL_CHARS = 2_048;
    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(2);

    /** What the supervisor is doing. */
    public enum State {
        /** Not running. */
        STOPPED,
        /** Started and loading the model. */
        STARTING,
        /** Answering requests at {@link #endpoint()}. */
        READY,
        /** Crashed (or asked to change threads) and being started again. */
        RESTARTING,
        /** Gave up after too many crashes; {@link #lastFailure()} says why. */
        FAILED
    }

    /**
     * Where the model's layers go: b11840's {@code --device} and {@code -ngl} ({@code --n-gpu-layers}). With
     * {@code -ngl auto}, b11840's default, its fitting step ({@code --fit on}, also its default) puts as many layers on
     * the GPU as its free memory holds with 1 GiB to spare, measured at launch, which is more exact than any estimate
     * made before the game and the desktop took their share.
     *
     * @param gpuBuild whether the build has a GPU backend (Vulkan, Metal); the processor build is given neither flag
     * @param device the {@code --device} list, such as {@code Vulkan0}, or {@code none} to use no GPU; empty to let
     *     llama.cpp choose (it prefers discrete GPUs, and uses an integrated one only when there is no other)
     * @param gpuLayers the layers to put on the GPU; empty for {@code auto}
     */
    public record Offload(boolean gpuBuild, Optional<String> device, OptionalInt gpuLayers) {

        /** The most layers a number may name; Gemma 4 12B has fewer than a hundred. */
        public static final int MAX_LAYERS = 999;

        // Before the constants below: their construction checks a device name against it.
        private static final Pattern DEVICES = Pattern.compile(
                "[A-Za-z][A-Za-z0-9_]{0,31}(,[A-Za-z][A-Za-z0-9_]{0,31})*");

        /** The processor build: no GPU flags at all. */
        public static final Offload NONE = new Offload(false, Optional.empty(), OptionalInt.empty());

        /** A GPU build kept off every GPU: {@code --device none -ngl 0}. */
        public static final Offload PROCESSOR = new Offload(true, Optional.of("none"), OptionalInt.of(0));

        public Offload {
            Objects.requireNonNull(device, "device");
            Objects.requireNonNull(gpuLayers, "gpuLayers");
            if (!gpuBuild && (device.isPresent() || gpuLayers.isPresent())) {
                throw new IllegalArgumentException("the processor build takes no device or layer count");
            }
            if (device.isPresent() && !DEVICES.matcher(device.get()).matches()) {
                throw new IllegalArgumentException("a device list is llama.cpp device names: " + device.get());
            }
            if (gpuLayers.isPresent() && (gpuLayers.getAsInt() < 0 || gpuLayers.getAsInt() > MAX_LAYERS)) {
                throw new IllegalArgumentException("a layer count is 0 to " + MAX_LAYERS);
            }
        }

        /**
         * @param device the device, empty for llama.cpp's choice
         * @param gpuLayers the layers, empty for {@code auto}
         * @return a GPU build's offload
         */
        public static Offload gpu(Optional<String> device, OptionalInt gpuLayers) {
            return new Offload(true, device, gpuLayers);
        }

        /** @return its flags */
        public List<String> arguments() {
            if (!gpuBuild) {
                return List.of();
            }
            List<String> arguments = new ArrayList<>();
            device.ifPresent(d -> {
                arguments.add("--device");
                arguments.add(d);
            });
            arguments.add("-ngl");
            arguments.add(gpuLayers.isPresent() ? Integer.toString(gpuLayers.getAsInt()) : "auto");
            return List.copyOf(arguments);
        }
    }

    /**
     * How to run the server.
     *
     * @param executable {@code llama-server}
     * @param model the GGUF weights
     * @param projector the multimodal projector, when one is to be loaded
     * @param contextTokens the context size
     * @param threads the most threads it is given (the frame-time guard may lower it)
     * @param environment extra environment, for example the build's library path
     * @param readyTimeout how long a launch may take to answer {@code /health}
     * @param maxRestarts crashes restarted in a row before giving up
     * @param offload where the layers go
     */
    public record Config(Path executable, Path model, Optional<Path> projector, int contextTokens, int threads,
            Map<String, String> environment, Duration readyTimeout, int maxRestarts, Offload offload) {

        public Config {
            Objects.requireNonNull(executable, "executable");
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(projector, "projector");
            environment = Map.copyOf(environment);
            Objects.requireNonNull(readyTimeout, "readyTimeout");
            Objects.requireNonNull(offload, "offload");
            if (contextTokens < 512 || threads < 1 || readyTimeout.isNegative() || readyTimeout.isZero()
                    || maxRestarts < 0) {
                throw new IllegalArgumentException("a llama-server needs a context of at least 512 tokens, a thread,"
                        + " a positive timeout and a non-negative restart limit");
            }
        }

        /** A configuration for the processor build, as before GPU builds were chosen. */
        public Config(Path executable, Path model, Optional<Path> projector, int contextTokens, int threads,
                Map<String, String> environment, Duration readyTimeout, int maxRestarts) {
            this(executable, model, projector, contextTokens, threads, environment, readyTimeout, maxRestarts,
                    Offload.NONE);
        }

        /**
         * The usual configuration: the frame-time guard's thread count, no extra environment, the default timeout and
         * restart limit.
         *
         * @param executable {@code llama-server}
         * @param model the weights
         * @param projector the projector, when there is one
         * @param contextTokens the context size
         * @param logicalCores the machine's logical processors
         * @return the configuration
         */
        public static Config of(Path executable, Path model, Optional<Path> projector, int contextTokens,
                int logicalCores) {
            return new Config(executable, model, projector, contextTokens, defaultThreads(logicalCores), Map.of(),
                    DEFAULT_READY_TIMEOUT, DEFAULT_MAX_RESTARTS, Offload.NONE);
        }

        /**
         * @param extra environment for the child, for example from {@link Platform#libraryEnvironment}
         * @return this configuration with it
         */
        public Config withEnvironment(Map<String, String> extra) {
            return new Config(executable, model, projector, contextTokens, threads, extra, readyTimeout, maxRestarts,
                    offload);
        }

        /**
         * @param timeout how long a launch may take
         * @return this configuration with it
         */
        public Config withReadyTimeout(Duration timeout) {
            return new Config(executable, model, projector, contextTokens, threads, environment, timeout, maxRestarts,
                    offload);
        }

        /**
         * @param next where the layers go
         * @return this configuration with it
         */
        public Config withOffload(Offload next) {
            return new Config(executable, model, projector, contextTokens, threads, environment, readyTimeout,
                    maxRestarts, next);
        }
    }

    /** Time, for tests to drive without waiting. */
    interface Ticker {

        Ticker SYSTEM = new Ticker() {
            @Override
            public long nanos() {
                return System.nanoTime();
            }

            @Override
            public void sleep(long millis) throws InterruptedException {
                Thread.sleep(millis);
            }
        };

        long nanos();

        void sleep(long millis) throws InterruptedException;
    }

    /** Free loopback ports, for tests to name. */
    @FunctionalInterface
    interface Ports {

        Ports SYSTEM = () -> {
            try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                return socket.getLocalPort();
            }
        };

        int freeLoopbackPort() throws IOException;
    }

    private final ProcessRunner runner;
    private final HttpTransport http;
    private final Config config;
    private final Ticker ticker;
    /** The environment variable llama-server reads its API key from (checked in b11840's {@code --help}). */
    public static final String API_KEY_VARIABLE = "LLAMA_API_KEY";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Ports ports;
    private final boolean shutdownHook;

    private final Object lock = new Object();
    private State state = State.STOPPED;
    private ProcessRunner.Running process;
    private ProcessRunner.Running readyProcess;
    private long readySince;
    private int port = -1;
    private String apiKey = "";
    private int threads;
    private long generation;
    private boolean stopping;
    private boolean relaunch;
    private Thread monitor;
    private Thread hook;
    private String lastFailure = "";
    private int restarts;
    private LlamaStartup startup;

    /**
     * @param runner starts the process
     * @param http checks its health
     * @param config how to run it
     */
    public LlamaServerSupervisor(ProcessRunner runner, HttpTransport http, Config config) {
        this(runner, http, config, Ticker.SYSTEM, Ports.SYSTEM, true);
    }

    LlamaServerSupervisor(ProcessRunner runner, HttpTransport http, Config config, Ticker ticker, Ports ports,
            boolean shutdownHook) {
        this.runner = Objects.requireNonNull(runner, "runner");
        this.http = Objects.requireNonNull(http, "http");
        this.config = Objects.requireNonNull(config, "config");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.ports = Objects.requireNonNull(ports, "ports");
        this.shutdownHook = shutdownHook;
        this.threads = config.threads();
    }

    /**
     * The frame-time guard's default: every logical processor but two, so the game keeps a render thread and a server
     * thread of its own, and never fewer than one.
     *
     * @param logicalCores the machine's logical processors
     * @return the thread count
     */
    public static int defaultThreads(int logicalCores) {
        return Math.max(1, logicalCores - 2);
    }

    /**
     * The command line for one launch.
     *
     * @param config how to run it
     * @param port the loopback port
     * @param threads the thread count
     * @return the program and its arguments
     */
    public static List<String> command(Config config, int port, int threads) {
        List<String> command = new ArrayList<>(List.of(config.executable().toString(),
                "--host", "127.0.0.1", "--port", Integer.toString(port), "--jinja",
                "-m", config.model().toString()));
        config.projector().ifPresent(projector -> {
            command.add("--mmproj");
            command.add(projector.toString());
        });
        // --offline: the local runtime never reaches the network, so nothing a player says leaves the machine through
        // it. --prio -1: it runs below the game, so a reply costs the game fewer frames. -lv 4: b11840 prints the
        // devices it uses and the layers it offloaded only at this verbosity; what it adds per request (slot and
        // sampler state, about 4 KB) names no prompt text and falls in the runner's bounded tail.
        command.addAll(List.of("-c", Integer.toString(config.contextTokens()), "-t", Integer.toString(threads),
                "--parallel", "1", "--no-webui", "--offline", "--prio", "-1", "-lv", "4"));
        command.addAll(config.offload().arguments());
        return List.copyOf(command);
    }

    /**
     * Asks a build which GPU devices it can use ({@code llama-server --list-devices}, which loads no model and exits).
     * The processor build lists none.
     *
     * @param runner starts it
     * @param executable {@code llama-server}
     * @param environment its environment, for example the build's library path
     * @param timeout how long it may take
     * @return the devices it lists, as {@code --device} names them
     * @throws IOException when it cannot be started, fails, or does not finish in time
     * @throws InterruptedException when interrupted while waiting
     */
    public static List<LlamaStartup.Device> listDevices(ProcessRunner runner, Path executable,
            Map<String, String> environment, Duration timeout) throws IOException, InterruptedException {
        Path directory = executable.toAbsolutePath().getParent();
        ProcessRunner.Running running = runner.start(new ProcessRunner.Spec(List.of(executable.toString(),
                "--list-devices"), directory == null ? Path.of(".") : directory, environment, Optional.empty()));
        Optional<Integer> exit;
        try {
            exit = running.waitFor(timeout.toMillis());
        } catch (InterruptedException interrupted) {
            running.stop();
            throw interrupted;
        }
        if (exit.isEmpty()) {
            running.stop();
            throw new IOException("llama-server --list-devices did not finish within " + timeout.toSeconds() + " s");
        }
        if (exit.get() != 0) {
            throw new IOException("llama-server --list-devices failed (exit code " + exit.get() + "): "
                    + tail(running.stderr()));
        }
        return LlamaStartup.parseDeviceList(running.stdout() + "\n" + running.stderr());
    }

    /**
     * Starts the server and waits until it answers {@code /health}.
     *
     * @param cancel stops the server, now or whenever it is cancelled later
     * @return the API's base URI
     * @throws IOException when it cannot be started or is not ready in time
     * @throws InterruptedException when interrupted while waiting
     * @throws CancelToken.CancelledException when cancelled or stopped while starting
     */
    public URI start(CancelToken cancel) throws IOException, InterruptedException {
        long launchGeneration;
        synchronized (lock) {
            if (state != State.STOPPED && state != State.FAILED) {
                throw new IllegalStateException("llama-server is already " + state);
            }
            stopping = false;
            relaunch = false;
            restarts = 0;
            lastFailure = "";
            startup = null;
            readyProcess = null;
            state = State.STARTING;
            launchGeneration = ++generation;
            lock.notifyAll();
        }
        installHook();
        cancel.onCancel(() -> {
            // Stopping waits for the process to exit; the thread that cancelled may be drawing the game.
            Thread stopper = new Thread(this::stop, "lumen-llama-stop");
            stopper.setDaemon(true);
            stopper.start();
        });
        try {
            launch(launchGeneration, cancel);
        } catch (IOException | InterruptedException | RuntimeException failed) {
            boolean ours;
            synchronized (lock) {
                ours = launchGeneration == generation && !stopping;
            }
            // Whatever went wrong, nothing may be left running; a cancelled start ends STOPPED, a failed one FAILED.
            stop();
            if (ours && !(failed instanceof CancelToken.CancelledException)) {
                synchronized (lock) {
                    lastFailure = bounded(String.valueOf(failed.getMessage()));
                    state = State.FAILED;
                    lock.notifyAll();
                }
            }
            throw failed;
        }
        Thread watcher = new Thread(() -> watch(launchGeneration, cancel), "lumen-llama-monitor");
        watcher.setDaemon(true);
        synchronized (lock) {
            if (launchGeneration != generation || stopping) {
                throw new CancelToken.CancelledException();
            }
            monitor = watcher;
        }
        watcher.start();
        return endpoint().orElseThrow(CancelToken.CancelledException::new);
    }

    /**
     * @return the key this launch requires of every request but {@code /health}, while ready; llama-server reads it
     *     from {@value #API_KEY_VARIABLE}
     */
    public Optional<String> apiKey() {
        synchronized (lock) {
            return state != State.READY || apiKey.isEmpty() ? Optional.empty() : Optional.of(apiKey);
        }
    }

    private static String newApiKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** @return the base URI of the OpenAI-compatible API ({@code http://127.0.0.1:N/v1/}), while ready */
    public Optional<URI> endpoint() {
        synchronized (lock) {
            if (state != State.READY || port < 0) {
                return Optional.empty();
            }
            return Optional.of(URI.create("http://127.0.0.1:" + port + "/v1/"));
        }
    }

    /** @return what the supervisor is doing */
    public State state() {
        synchronized (lock) {
            return state;
        }
    }

    /** @return the threads the server is (or will next be) started with */
    public int threads() {
        synchronized (lock) {
            return threads;
        }
    }

    /** @return how many crashes have been restarted since {@link #start} */
    public int restarts() {
        synchronized (lock) {
            return restarts;
        }
    }

    /** @return why the last launch failed or the last crash happened, with its standard error's tail, bounded */
    public String lastFailure() {
        synchronized (lock) {
            return lastFailure;
        }
    }

    /**
     * @return what the current launch said about where the model went, read from its startup log once it answered
     *     {@code /health}; empty before then, and from a crash until the restarted server is ready
     */
    public Optional<LlamaStartup> startup() {
        synchronized (lock) {
            return Optional.ofNullable(startup);
        }
    }

    /** @return the running server's standard error so far, bounded by the runner */
    public String stderr() {
        ProcessRunner.Running running;
        synchronized (lock) {
            running = process;
        }
        return running == null ? "" : running.stderr();
    }

    /**
     * Waits until the server is ready, or has stopped or failed.
     *
     * @param timeout how long to wait
     * @return whether it is ready
     * @throws InterruptedException when interrupted
     */
    public boolean awaitReady(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (lock) {
            while (state == State.STARTING || state == State.RESTARTING) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    break;
                }
                lock.wait(Math.max(1, left / 1_000_000));
            }
            return state == State.READY;
        }
    }

    /**
     * Sets the threads the server runs with, between one and {@link Config#threads()}: the frame-time guard. A change
     * while it is running restarts it (not counted as a crash); otherwise it applies at the next launch.
     *
     * @param requested the threads wanted
     * @return the threads it will run with
     */
    public int limitThreads(int requested) {
        ProcessRunner.Running running;
        int next = Math.max(1, Math.min(requested, config.threads()));
        synchronized (lock) {
            if (next == threads) {
                return threads;
            }
            threads = next;
            if (state != State.READY || process == null) {
                return threads;
            }
            relaunch = true;
            running = process;
        }
        running.stop();
        return next;
    }

    /** Stops the server and its watcher. Safe to call at any time, more than once, from any thread. */
    public void stop() {
        ProcessRunner.Running running;
        Thread watcher;
        synchronized (lock) {
            stopping = true;
            generation++;
            running = process;
            process = null;
            port = -1;
            watcher = monitor;
            monitor = null;
            state = State.STOPPED;
            lock.notifyAll();
        }
        if (watcher != null && watcher != Thread.currentThread()) {
            watcher.interrupt();
        }
        if (running != null) {
            running.stop();
        }
        removeHook();
    }

    @Override
    public void close() {
        stop();
    }

    // ------------------------------------------------------------------------------------------------------------

    private void launch(long launchGeneration, CancelToken cancel) throws IOException, InterruptedException {
        int launchThreads;
        synchronized (lock) {
            launchThreads = threads;
        }
        int chosenPort = ports.freeLoopbackPort();
        Path directory = config.executable().toAbsolutePath().getParent();
        // A key of its own for every launch, in its environment and never its command line, which every user of the
        // machine can read: no other process may use the player's model, or read what is said to it.
        String launchKey = newApiKey();
        Map<String, String> environment = new LinkedHashMap<>(config.environment());
        environment.put(API_KEY_VARIABLE, launchKey);
        ProcessRunner.Running running = runner.start(new ProcessRunner.Spec(command(config, chosenPort, launchThreads),
                directory == null ? Path.of(".") : directory, environment, Optional.empty()));
        boolean abandoned;
        synchronized (lock) {
            abandoned = stopping || launchGeneration != generation;
            if (!abandoned) {
                process = running;
                port = chosenPort;
                apiKey = launchKey;
            }
        }
        if (abandoned) {
            running.stop();
            throw new CancelToken.CancelledException();
        }
        long deadline = ticker.nanos() + config.readyTimeout().toNanos();
        while (true) {
            synchronized (lock) {
                if (stopping || launchGeneration != generation) {
                    throw new CancelToken.CancelledException();
                }
            }
            cancel.check();
            if (!running.alive()) {
                throw new IOException(describeExit(running, "exited while loading the model"));
            }
            if (healthy(chosenPort) && running.alive()) {
                // Ready means loaded, so the startup log is complete; it is read from the runner's head capture,
                // which a long evening of request logging cannot push out.
                LlamaStartup said = LlamaStartup.parse(running.stderrHead() + "\n" + running.stdoutHead());
                synchronized (lock) {
                    if (process != running || stopping) {
                        throw new CancelToken.CancelledException();
                    }
                    startup = said;
                    state = State.READY;
                    readyProcess = running;
                    readySince = ticker.nanos();
                    lock.notifyAll();
                    return;
                }
            }
            if (ticker.nanos() - deadline > 0) {
                running.stop();
                throw new IOException("llama-server was not ready within " + config.readyTimeout().toSeconds()
                        + " s: " + tail(running.stderr()));
            }
            ticker.sleep(POLL_MILLIS);
        }
    }

    private boolean healthy(int healthPort) throws InterruptedException {
        URI health = URI.create("http://127.0.0.1:" + healthPort + "/health");
        try (HttpTransport.Response response = http.send(HttpTransport.Request.get(health, HEALTH_TIMEOUT))) {
            response.body().readNBytes(4_096);
            return response.status() == 200;
        } catch (IOException notYet) {
            // Not listening yet, or reset while loading: try again on the next poll.
            return false;
        }
    }

    private void watch(long watchGeneration, CancelToken cancel) {
        int consecutive = 0;
        try {
            while (true) {
                ticker.sleep(MONITOR_MILLIS);
                ProcessRunner.Running crashed;
                boolean asked;
                boolean wasStable;
                synchronized (lock) {
                    if (stopping || watchGeneration != generation) {
                        return;
                    }
                    if (process != null && process.alive()) {
                        continue;
                    }
                    crashed = process;
                    process = null;
                    port = -1;
                    asked = relaunch;
                    relaunch = false;
                    wasStable = crashed != null && crashed == readyProcess
                            && ticker.nanos() - readySince >= STABLE_NANOS;
                    // A crash is judged once: the dead process must never look stable again on a later pass.
                    readyProcess = null;
                    // What the dead process said is no longer true; the next launch's own log replaces it once ready.
                    startup = null;
                    state = State.RESTARTING;
                    lock.notifyAll();
                }
                if (!asked) {
                    if (wasStable) {
                        consecutive = 0;
                    }
                    consecutive++;
                    // With no process at all, the launch that failed to start one already left its reason.
                    String why = crashed == null ? "" : describeExit(crashed, "crashed");
                    synchronized (lock) {
                        if (!why.isEmpty()) {
                            lastFailure = bounded(why);
                        }
                    }
                    if (consecutive > config.maxRestarts()) {
                        synchronized (lock) {
                            if (watchGeneration == generation && !stopping) {
                                state = State.FAILED;
                                process = null;
                                port = -1;
                                monitor = null;
                                lock.notifyAll();
                            }
                        }
                        removeHook();
                        return;
                    }
                    synchronized (lock) {
                        restarts++;
                    }
                    ticker.sleep(backoffMillis(consecutive));
                }
                try {
                    launch(watchGeneration, cancel);
                } catch (IOException failed) {
                    synchronized (lock) {
                        lastFailure = bounded(String.valueOf(failed.getMessage()));
                    }
                    // The failed launch's process is gone (or never was), so the next pass counts it and backs off.
                } catch (CancelToken.CancelledException cancelled) {
                    return;
                }
            }
        } catch (InterruptedException interrupted) {
            // stop() interrupts the watcher; it has nothing left to do.
        }
    }

    /**
     * @param attempt the crash being restarted, from 1
     * @return how long to wait first: 1 s, doubling, at most 30 s
     */
    static long backoffMillis(int attempt) {
        int shift = Math.min(Math.max(attempt - 1, 0), 15);
        return Math.min(BACKOFF_BASE_MILLIS << shift, BACKOFF_CAP_MILLIS);
    }

    private static String describeExit(ProcessRunner.Running running, String what) {
        Optional<Integer> code = Optional.empty();
        try {
            code = running.waitFor(0);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return "llama-server " + what + code.map(c -> " (exit code " + c + ")").orElse("") + ": "
                + tail(running.stderr());
    }

    private static String tail(String text) {
        String trimmed = text.strip();
        return trimmed.length() <= FAILURE_TAIL_CHARS ? trimmed
                : "..." + trimmed.substring(trimmed.length() - FAILURE_TAIL_CHARS);
    }

    private static String bounded(String text) {
        return text.length() <= FAILURE_TAIL_CHARS * 2 ? text : text.substring(0, FAILURE_TAIL_CHARS * 2) + "...";
    }

    private void installHook() {
        if (!shutdownHook) {
            return;
        }
        synchronized (lock) {
            if (hook != null) {
                return;
            }
            hook = new Thread(this::stop, "lumen-llama-shutdown");
        }
        try {
            Runtime.getRuntime().addShutdownHook(hook);
        } catch (IllegalStateException shuttingDown) {
            // The JVM is already exiting; the process will be stopped by whoever is stopping it.
        }
    }

    private void removeHook() {
        Thread registered;
        synchronized (lock) {
            registered = hook;
            hook = null;
        }
        if (registered == null || registered == Thread.currentThread()) {
            return;
        }
        try {
            Runtime.getRuntime().removeShutdownHook(registered);
        } catch (IllegalStateException shuttingDown) {
            // The hook is running or about to: it calls stop(), which is safe twice.
        }
    }
}
