package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0136 D10: llama-server runs outside the JVM, is health-checked, restarted within bounds, and always stopped. */
class LlamaServerSupervisorTest {

    private static final Path EXE = Path.of("/opt/lumen/bin/llama/llama-b11840/llama-server").toAbsolutePath();
    private static final Path MODEL = Path.of("/opt/lumen/models/gemma-4-e2b/gemma-4-E2B-it-Q4_0.gguf");
    private static final Path PROJECTOR = Path.of("/opt/lumen/models/gemma-4-e2b/mmproj-gemma-4-E2B-it-Q8_0.gguf");

    private final FakeRunner runner = new FakeRunner();
    private final FakeTicker ticker = new FakeTicker();
    private final AtomicInteger nextPort = new AtomicInteger(40_000);
    private final AtomicInteger healthCalls = new AtomicInteger();
    private volatile ToIntFunction<URI> health = uri -> 200;
    private final HttpTransport http = request -> {
        healthCalls.incrementAndGet();
        int status = health.applyAsInt(request.uri());
        if (status < 0) {
            throw new ConnectException("connection refused");
        }
        return new Answer(status);
    };
    private LlamaServerSupervisor supervisor;

    private LlamaServerSupervisor supervisor(LlamaServerSupervisor.Config config) {
        supervisor = new LlamaServerSupervisor(runner, http, config, ticker, nextPort::getAndIncrement, false);
        return supervisor;
    }

    private static LlamaServerSupervisor.Config config(int cores) {
        return LlamaServerSupervisor.Config.of(EXE, MODEL, Optional.of(PROJECTOR), 8_192, cores)
                .withEnvironment(Map.of("LD_LIBRARY_PATH", "/opt/lumen/bin/llama/llama-b11840"));
    }

    @AfterEach
    void stopEverything() {
        if (supervisor != null) {
            supervisor.stop();
        }
    }

    @Test
    @DisplayName("the command line is exactly the checked b11840 flags, with the projector only when there is one")
    void commandLine() {
        LlamaServerSupervisor.Config config = config(8);
        assertEquals(List.of(EXE.toString(), "--host", "127.0.0.1", "--port", "41234", "--jinja", "-m",
                MODEL.toString(), "--mmproj", PROJECTOR.toString(), "-c", "8192", "-t", "6", "--parallel", "1",
                "--no-webui", "--offline", "--prio", "-1", "-lv", "4"),
                LlamaServerSupervisor.command(config, 41_234, 6));
        LlamaServerSupervisor.Config textOnly = LlamaServerSupervisor.Config.of(EXE, MODEL, Optional.empty(), 4_096, 4);
        assertEquals(List.of(EXE.toString(), "--host", "127.0.0.1", "--port", "1", "--jinja", "-m", MODEL.toString(),
                "-c", "4096", "-t", "2", "--parallel", "1", "--no-webui", "--offline", "--prio", "-1", "-lv", "4"),
                LlamaServerSupervisor.command(textOnly, 1, 2));
    }

    @Test
    @DisplayName("a GPU build is given --device and -ngl, the processor build neither, as b11840's --help names them")
    void offloadFlags() {
        LlamaServerSupervisor.Config base = LlamaServerSupervisor.Config.of(EXE, MODEL, Optional.empty(), 8_192, 16);
        List<String> auto = LlamaServerSupervisor.command(base.withOffload(LlamaServerSupervisor.Offload.gpu(
                Optional.of("Vulkan0"), OptionalInt.empty())), 1, 14);
        assertEquals(List.of("-lv", "4", "--device", "Vulkan0", "-ngl", "auto"), auto.subList(auto.size() - 6,
                auto.size()));
        List<String> twenty = LlamaServerSupervisor.command(base.withOffload(LlamaServerSupervisor.Offload.gpu(
                Optional.empty(), OptionalInt.of(20))), 1, 14);
        assertEquals(List.of("-lv", "4", "-ngl", "20"), twenty.subList(twenty.size() - 4, twenty.size()),
                "no --device: llama.cpp chooses, discrete before integrated");
        List<String> processor = LlamaServerSupervisor.command(base.withOffload(
                LlamaServerSupervisor.Offload.PROCESSOR), 1, 14);
        assertEquals(List.of("--device", "none", "-ngl", "0"), processor.subList(processor.size() - 4,
                processor.size()));
        assertEquals(List.of(), LlamaServerSupervisor.Offload.NONE.arguments());
        assertThrows(IllegalArgumentException.class, () -> new LlamaServerSupervisor.Offload(false,
                Optional.of("Vulkan0"), OptionalInt.empty()), "the processor build has no device to name");
        assertThrows(IllegalArgumentException.class, () -> LlamaServerSupervisor.Offload.gpu(
                Optional.of("Vulkan0; rm -rf"), OptionalInt.empty()));
        assertThrows(IllegalArgumentException.class, () -> LlamaServerSupervisor.Offload.gpu(Optional.empty(),
                OptionalInt.of(1_000)));
    }

    @Test
    @DisplayName("once ready, what the server said about its devices and layers is read from its startup log")
    void readsTheStartupLog() throws Exception {
        runner.factory = index -> FakeRunning.live().withStderr(LlamaStartupTest.ALL_ON_RTX);
        assertTrue(supervisor(config(8)).startup().isEmpty(), "nothing is known before it starts");
        supervisor.start(CancelToken.NONE);
        LlamaStartup startup = supervisor.startup().orElseThrow();
        assertTrue(startup.allLayersOnGpu());
        assertEquals("NVIDIA GeForce RTX 4070 Laptop GPU (Vulkan0)", startup.deviceNames());
    }

    @Test
    @DisplayName("--list-devices is run with the build's environment and read; a failure says why")
    void listsDevices() throws Exception {
        runner.factory = index -> FakeRunning.dead(0, "").withStdout("Available devices:\n"
                + "  Vulkan0: NVIDIA GeForce RTX 4070 Laptop GPU (7948 MiB, 7180 MiB free)\n");
        List<LlamaStartup.Device> devices = LlamaServerSupervisor.listDevices(runner, EXE,
                Map.of("PATH", "C:\\lumen\\bin"), Duration.ofSeconds(5));
        assertEquals(List.of(new LlamaStartup.Device("Vulkan0", "NVIDIA GeForce RTX 4070 Laptop GPU", 7948, 7180)),
                devices);
        ProcessRunner.Spec spec = runner.started.get(0);
        assertEquals(List.of(EXE.toString(), "--list-devices"), spec.command());
        assertEquals("C:\\lumen\\bin", spec.environment().get("PATH"));
        runner.factory = index -> FakeRunning.dead(1, "ggml_vulkan: no devices");
        IOException failed = assertThrows(IOException.class, () -> LlamaServerSupervisor.listDevices(runner, EXE,
                Map.of(), Duration.ofSeconds(5)));
        assertTrue(failed.getMessage().contains("exit code 1"), failed.getMessage());
        runner.factory = index -> FakeRunning.live();
        assertThrows(IOException.class, () -> LlamaServerSupervisor.listDevices(runner, EXE, Map.of(),
                Duration.ofMillis(1)), "a hung listing is stopped");
        assertFalse(runner.processes.get(runner.processes.size() - 1).alive());
    }

    @Test
    @DisplayName("the frame-time guard leaves two processors to the game, and never runs on fewer than one")
    void defaultThreads() {
        assertEquals(1, LlamaServerSupervisor.defaultThreads(1));
        assertEquals(1, LlamaServerSupervisor.defaultThreads(2));
        assertEquals(1, LlamaServerSupervisor.defaultThreads(3));
        assertEquals(2, LlamaServerSupervisor.defaultThreads(4));
        assertEquals(14, LlamaServerSupervisor.defaultThreads(16));
        assertEquals(6, config(8).threads());
    }

    @Test
    @DisplayName("start polls /health through refusals and 503s until it answers 200, then exposes the endpoint")
    void startsWhenHealthy() throws Exception {
        AtomicInteger polls = new AtomicInteger();
        health = uri -> {
            int poll = polls.getAndIncrement();
            return poll < 2 ? -1 : poll < 4 ? 503 : 200;
        };
        URI endpoint = supervisor(config(8)).start(CancelToken.NONE);
        assertEquals(URI.create("http://127.0.0.1:40000/v1/"), endpoint);
        assertEquals(Optional.of(endpoint), supervisor.endpoint());
        assertEquals(LlamaServerSupervisor.State.READY, supervisor.state());
        assertEquals(5, polls.get());
        ProcessRunner.Spec spec = runner.started.get(0);
        assertEquals(EXE.getParent(), spec.workingDirectory());
        assertEquals("/opt/lumen/bin/llama/llama-b11840", spec.environment().get("LD_LIBRARY_PATH"));
        assertTrue(spec.stdin().isEmpty());
        assertEquals("--port", spec.command().get(3));
        assertEquals("40000", spec.command().get(4));
        String key = spec.environment().get(LlamaServerSupervisor.API_KEY_VARIABLE);
        assertTrue(key != null && key.matches("[0-9a-f]{64}"), "a fresh 256-bit key for the launch: " + key);
        assertEquals(Optional.of(key), supervisor.apiKey());
        assertTrue(spec.command().stream().noneMatch(argument -> argument.contains(key)),
                "the key is never on the command line, which every user of the machine can read");
        supervisor.stop();
        assertTrue(supervisor.apiKey().isEmpty());
        assertEquals(1, runner.processes.get(0).stops.get());
        assertFalse(runner.processes.get(0).alive());
        assertEquals(LlamaServerSupervisor.State.STOPPED, supervisor.state());
        assertTrue(supervisor.endpoint().isEmpty());
        supervisor.stop();
        assertEquals(LlamaServerSupervisor.State.STOPPED, supervisor.state(), "stopping twice is harmless");
    }

    @Test
    @DisplayName("a server that exits while loading fails the start with its exit code and standard error")
    void exitWhileLoading() {
        runner.factory = index -> FakeRunning.dead(1, "llama_model_load: error loading model: tensor data not"
                + " within file bounds");
        health = uri -> -1;
        IOException failed = assertThrows(IOException.class, () -> supervisor(config(8)).start(CancelToken.NONE));
        assertTrue(failed.getMessage().contains("exit code 1"), failed.getMessage());
        assertTrue(failed.getMessage().contains("error loading model"), failed.getMessage());
        assertEquals(LlamaServerSupervisor.State.FAILED, supervisor.state());
        assertTrue(supervisor.lastFailure().contains("error loading model"));
    }

    @Test
    @DisplayName("a server that never becomes healthy is stopped when the ready timeout passes")
    void readyTimeout() {
        health = uri -> 503;
        LlamaServerSupervisor.Config config = config(8).withReadyTimeout(Duration.ofSeconds(2));
        IOException failed = assertThrows(IOException.class, () -> supervisor(config).start(CancelToken.NONE));
        assertTrue(failed.getMessage().contains("not ready within 2 s"), failed.getMessage());
        assertFalse(runner.processes.get(0).alive());
        assertTrue(runner.processes.get(0).stops.get() >= 1);
        assertEquals(LlamaServerSupervisor.State.FAILED, supervisor.state());
    }

    @Test
    @DisplayName("cancelling while the model loads stops the server and ends STOPPED, not FAILED")
    void cancelWhileLoading() throws Exception {
        health = uri -> 503;
        CancelToken cancel = new CancelToken();
        Thread canceller = new Thread(() -> {
            await(() -> healthCalls.get() >= 2);
            cancel.cancel();
        });
        canceller.start();
        assertThrows(CancelToken.CancelledException.class, () -> supervisor(config(8)).start(cancel));
        canceller.join();
        await(() -> !runner.processes.get(0).alive());
        assertEquals(LlamaServerSupervisor.State.STOPPED, supervisor.state());
        assertEquals("", supervisor.lastFailure());
    }

    @Test
    @DisplayName("cancelling a running server's token stops it")
    void cancelAfterReady() throws Exception {
        CancelToken cancel = new CancelToken();
        supervisor(config(8)).start(cancel);
        cancel.cancel();
        await(() -> !runner.processes.get(0).alive());
        await(() -> supervisor.state() == LlamaServerSupervisor.State.STOPPED);
    }

    @Test
    @DisplayName("a crash is restarted on a new port after a one-second back-off, and the crash is kept")
    void crashIsRestarted() throws Exception {
        supervisor(config(8)).start(CancelToken.NONE);
        runner.processes.get(0).crash(139, "ggml_abort: GGML_ASSERT failed");
        await(() -> runner.started.size() == 2 && supervisor.state() == LlamaServerSupervisor.State.READY);
        assertEquals(Optional.of(URI.create("http://127.0.0.1:40001/v1/")), supervisor.endpoint());
        assertEquals(1, supervisor.restarts());
        assertTrue(supervisor.lastFailure().contains("exit code 139"), supervisor.lastFailure());
        assertTrue(supervisor.lastFailure().contains("GGML_ASSERT"), supervisor.lastFailure());
        assertTrue(ticker.sleeps.contains(LlamaServerSupervisor.BACKOFF_BASE_MILLIS), ticker.sleeps.toString());
    }

    @Test
    @DisplayName("a crash clears what the dead server said; the restarted one's own startup log replaces it")
    void crashClearsTheStartupLog() throws Exception {
        runner.factory = index -> index == 0 ? FakeRunning.live().withStderr(LlamaStartupTest.ALL_ON_RTX)
                : index == 1 ? FakeRunning.live().withStderr(LlamaStartupTest.PROCESSOR_BUILD)
                        : FakeRunning.dead(134, "abort " + index);
        supervisor(config(8)).start(CancelToken.NONE);
        assertTrue(supervisor.startup().orElseThrow().onGpu());
        runner.processes.get(0).crash(139, "ggml_abort");
        await(() -> runner.started.size() == 2 && supervisor.state() == LlamaServerSupervisor.State.READY);
        assertFalse(supervisor.startup().orElseThrow().onGpu(), "the second launch's log, not the first's");
        runner.processes.get(1).crash(139, "ggml_abort");
        await(() -> supervisor.state() == LlamaServerSupervisor.State.FAILED);
        assertTrue(supervisor.startup().isEmpty(), "a failed server reports no layers on any device");
    }

    @Test
    @DisplayName("after too many crashes in a row it gives up as FAILED, having backed off 1, 2 and 4 seconds")
    void givesUp() throws Exception {
        runner.factory = index -> index == 0 ? FakeRunning.live() : FakeRunning.dead(134, "abort " + index);
        LlamaServerSupervisor.Config config = new LlamaServerSupervisor.Config(EXE, MODEL, Optional.empty(), 8_192, 2,
                Map.of(), Duration.ofMinutes(5), 3);
        supervisor(config).start(CancelToken.NONE);
        runner.processes.get(0).crash(134, "abort 0");
        await(() -> supervisor.state() == LlamaServerSupervisor.State.FAILED);
        assertEquals(4, runner.started.size(), "the first launch and three restarts");
        assertEquals(3, supervisor.restarts());
        List<Long> backoffs = ticker.sleeps.stream().filter(ms -> ms >= LlamaServerSupervisor.BACKOFF_BASE_MILLIS)
                .toList();
        assertEquals(List.of(1_000L, 2_000L, 4_000L), backoffs);
        assertTrue(supervisor.endpoint().isEmpty());
        assertTrue(supervisor.lastFailure().contains("abort 3"), supervisor.lastFailure());
    }

    @Test
    @DisplayName("lowering the threads restarts the server with -t lowered, at once and not counted as a crash")
    void limitThreads() throws Exception {
        supervisor(config(8)).start(CancelToken.NONE);
        assertEquals(6, supervisor.threads());
        assertEquals(2, supervisor.limitThreads(2));
        await(() -> runner.started.size() == 2 && supervisor.state() == LlamaServerSupervisor.State.READY);
        assertFalse(runner.processes.get(0).alive());
        assertEquals("2", argumentAfter(runner.started.get(1).command(), "-t"));
        assertEquals(0, supervisor.restarts());
        assertFalse(ticker.sleeps.contains(LlamaServerSupervisor.BACKOFF_BASE_MILLIS), "no crash back-off");
        assertEquals(6, supervisor.limitThreads(64), "never more than configured");
        await(() -> runner.started.size() == 3 && supervisor.state() == LlamaServerSupervisor.State.READY);
        assertEquals("6", argumentAfter(runner.started.get(2).command(), "-t"));
        assertEquals(6, supervisor.limitThreads(6), "an unchanged count restarts nothing");
        assertEquals(1, supervisor.limitThreads(0));
        await(() -> runner.started.size() == 4);
    }

    @Test
    @DisplayName("a running supervisor cannot be started twice; a failed or stopped one can be started again")
    void lifecycle() throws Exception {
        supervisor(config(8)).start(CancelToken.NONE);
        assertThrows(IllegalStateException.class, () -> supervisor.start(CancelToken.NONE));
        supervisor.stop();
        supervisor.start(CancelToken.NONE);
        assertEquals(LlamaServerSupervisor.State.READY, supervisor.state());
        assertTrue(supervisor.awaitReady(Duration.ofMillis(10)));
    }

    @Test
    @DisplayName("back-off doubles from one second to a 30 second ceiling")
    void backoff() {
        assertEquals(1_000, LlamaServerSupervisor.backoffMillis(1));
        assertEquals(2_000, LlamaServerSupervisor.backoffMillis(2));
        assertEquals(4_000, LlamaServerSupervisor.backoffMillis(3));
        assertEquals(16_000, LlamaServerSupervisor.backoffMillis(5));
        assertEquals(30_000, LlamaServerSupervisor.backoffMillis(6));
        assertEquals(30_000, LlamaServerSupervisor.backoffMillis(60));
    }

    private static String argumentAfter(List<String> command, String flag) {
        return command.get(command.indexOf(flag) + 1);
    }

    private static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not reached within 10 s");
            }
            try {
                Thread.sleep(2);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }
    }

    private record Answer(int status) implements HttpTransport.Response {

        @Override
        public Optional<String> header(String name) {
            return Optional.empty();
        }

        @Override
        public InputStream body() {
            return new ByteArrayInputStream(status == 200 ? "{\"status\":\"ok\"}".getBytes()
                    : "{\"error\":{\"code\":503,\"message\":\"Loading model\"}}".getBytes());
        }

        @Override
        public void close() {
        }
    }

    /** Time that passes only when slept, so back-offs and timeouts take a few real milliseconds. */
    private static final class FakeTicker implements LlamaServerSupervisor.Ticker {

        final List<Long> sleeps = new CopyOnWriteArrayList<>();
        private final AtomicLong now = new AtomicLong();

        @Override
        public long nanos() {
            return now.get();
        }

        @Override
        public void sleep(long millis) throws InterruptedException {
            sleeps.add(millis);
            now.addAndGet(millis * 1_000_000L);
            Thread.sleep(1);
        }
    }

    private static final class FakeRunner implements ProcessRunner {

        final List<Spec> started = new CopyOnWriteArrayList<>();
        final List<FakeRunning> processes = new CopyOnWriteArrayList<>();
        volatile IntFunction<FakeRunning> factory = index -> FakeRunning.live();

        @Override
        public Running start(Spec spec) {
            FakeRunning running = factory.apply(started.size());
            started.add(spec);
            processes.add(running);
            return running;
        }
    }

    private static final class FakeRunning implements ProcessRunner.Running {

        final AtomicInteger stops = new AtomicInteger();
        private volatile boolean alive;
        private volatile int exitCode;
        private volatile String stderr = "";
        private volatile String stdout = "";

        static FakeRunning live() {
            FakeRunning running = new FakeRunning();
            running.alive = true;
            return running;
        }

        static FakeRunning dead(int code, String stderr) {
            FakeRunning running = new FakeRunning();
            running.crash(code, stderr);
            return running;
        }

        FakeRunning withStderr(String text) {
            stderr = text;
            return this;
        }

        FakeRunning withStdout(String text) {
            stdout = text;
            return this;
        }

        void crash(int code, String error) {
            exitCode = code;
            stderr = error;
            alive = false;
        }

        @Override
        public boolean alive() {
            return alive;
        }

        @Override
        public Optional<Integer> waitFor(long timeoutMillis) {
            return alive ? Optional.empty() : Optional.of(exitCode);
        }

        @Override
        public String stdout() {
            return stdout;
        }

        @Override
        public String stderr() {
            return stderr;
        }

        @Override
        public void stop() {
            stops.incrementAndGet();
            if (alive) {
                exitCode = 143;
            }
            alive = false;
        }
    }
}
