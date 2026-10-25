package dev.voidcraft.client.lumen.runtime;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.SystemProcessRunner;
import dev.voidcraft.client.lumen.services.LocalRuntimeService;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * The live check of GPU inference (ADR-0136 D10), run by {@code LumenRuntimeLiveCheck gpu}: on the machine it runs on,
 * it scans the graphics adapters with the real helpers, prints the recommendation, downloads the Vulkan build through
 * {@link LocalRuntimeService}'s own plan and approval into a scratch game directory (SHA-256 checked by
 * {@link Downloader}), decides each launch with {@link LocalRuntimeService#choose}, and starts {@code llama-server}
 * through {@link LlamaServerSupervisor} against a model it only reads. For each launch it prints what the server's
 * startup log says (device, layers, buffers), the GPU memory in use while it runs, the speed on a short and a
 * 2,152-token prompt, and that every process ended. The recommended launch also answers one request with an
 * OpenAI-style {@code tools} array, which must come back as a structured {@code tool_calls} entry.
 *
 * <p>It needs a GPU build for this platform (Windows or Linux on x64) and an internet connection the first time. It is
 * a program, not a test: {@code ./gradlew test} never runs it.
 */
final class LumenGpuLiveCheck {

    private static final Pattern STARTUP_LINE = Pattern.compile(
            ".*(- Vulkan\\d|using device|offloaded|model buffer size|KV buffer size|compute buffer size"
                    + "|projected to use|will leave).*");

    private LumenGpuLiveCheck() {
    }

    /** What one launch measured. */
    private record Measured(String label, String offload, String shortRate, String longRate) {
    }

    /**
     * @param gameDir an empty scratch game directory the Vulkan build is downloaded into
     * @param model a Gemma 4 E4B GGUF, read only
     * @param cpuServer the processor build's {@code llama-server}, read only, to compare with
     * @throws Exception when a check fails
     */
    static void run(Path gameDir, Path model, Optional<Path> cpuServer) throws Exception {
        Platform platform = Platform.current().orElseThrow();
        HardwareProfile hardware = LumenRuntimeLiveCheck.scan(gameDir.resolve("voidcraft").resolve("lumen"));
        Recommendation advice = ModelCatalog.recommend(hardware);
        ProcessRunner runner = new SystemProcessRunner();
        HttpTransport http = HttpTransport.system();

        LocalRuntimeService service = new LocalRuntimeService(gameDir, runner, http);
        String planId = LocalRuntimeService.runtimePlanId(ModelCatalog.Accelerator.VULKAN);
        List<LumenServices.LocalRuntime.PlannedFile> plan = service.plan(planId);
        System.out.println("plan " + planId + ":");
        plan.forEach(file -> System.out.println("  " + file.name() + " " + file.bytes() + " bytes from " + file.host()
                + " (" + file.licence() + ")"));
        long downloadStarted = System.nanoTime();
        String[] lastLine = {""};
        service.download(planId, plan, (fraction, line) -> {
            if (!line.equals(lastLine[0])) {
                lastLine[0] = line;
                System.out.println("  download: " + line);
            }
        }, new CancelToken()).get(10, TimeUnit.MINUTES);
        System.out.printf("downloaded and unpacked in %.1f s%n", (System.nanoTime() - downloadStarted) / 1e9);
        ModelCatalog.RuntimeBuild vulkan = ModelCatalog.llamaBuild(platform, ModelCatalog.Accelerator.VULKAN)
                .orElseThrow();
        Path vulkanServer = service.layout().program(vulkan, "llama-server");
        Path verified = service.layout().cache().resolve(vulkan.archives().get(0).fileName() + ".verified");
        System.out.println("installed: " + vulkanServer + " " + Files.isRegularFile(vulkanServer) + "; verified record "
                + (Files.isRegularFile(verified) ? Files.readString(verified).strip() : "absent")
                + "; catalog sha256 " + vulkan.archives().get(0).sha256());
        System.out.println("plan again: " + service.plan(planId).size() + " files left to fetch");
        service.shutdown();

        List<Measured> measured = new ArrayList<>();
        LumenSettings.Local auto = new LumenSettings.Local(ModelCatalog.GEMMA_4_E4B.id(), false, 0);
        java.util.function.Predicate<ModelCatalog.RuntimeBuild> installed = build -> Files.isRegularFile(
                service.layout().program(build, "llama-server"));
        Map<String, String> vulkanEnvironment = platform.libraryEnvironment(service.layout().libraries(vulkan));

        LocalRuntimeService.Choice recommended = LocalRuntimeService.choose(auto, advice, platform, installed);
        measured.add(launch("automatic", recommended, vulkanServer, vulkanEnvironment, model, hardware, runner, http,
                true));

        Optional<HardwareProfile.Gpu> integrated = hardware.gpus().stream()
                .filter(gpu -> gpu.kind() == HardwareProfile.GpuKind.INTEGRATED
                        && gpu.vulkan() != HardwareProfile.VulkanSupport.NOT_EXPOSED).findFirst();
        if (integrated.isPresent()) {
            LocalRuntimeService.Choice igpu = LocalRuntimeService.choose(auto.withBackend(LumenSettings.Backend.VULKAN)
                    .withDevice(integrated.get().name()), advice, platform, installed);
            measured.add(launch("Vulkan, device " + integrated.get().name(), igpu, vulkanServer, vulkanEnvironment,
                    model, hardware, runner, http, false));
        }

        LocalRuntimeService.Choice cpuOverride = LocalRuntimeService.choose(auto.withBackend(LumenSettings.Backend.CPU),
                advice, platform, installed);
        measured.add(launch("CPU override (Vulkan build only installed)", cpuOverride, vulkanServer,
                vulkanEnvironment, model, hardware, runner, http, false));

        if (cpuServer.isPresent()) {
            ModelCatalog.RuntimeBuild cpuBuild = ModelCatalog.llamaBuild(platform, ModelCatalog.Accelerator.CPU)
                    .orElseThrow();
            LocalRuntimeService.Choice processor = new LocalRuntimeService.Choice(cpuBuild, false, Optional.empty(),
                    false, java.util.OptionalInt.empty(), List.of());
            measured.add(launch("processor build", processor, cpuServer.get(),
                    platform.libraryEnvironment(cpuServer.get().getParent()), model, hardware, runner, http, false));
        }

        System.out.println();
        System.out.println("summary (Gemma 4 E4B Q4_0, -c 8192, short = Benchmark's fixed request, long = 2,152-token"
                + " prompt and 64 tokens, second run of each):");
        for (Measured m : measured) {
            System.out.println("  " + m.label() + ": " + m.offload());
            System.out.println("      short: " + m.shortRate());
            System.out.println("      long:  " + m.longRate());
        }
    }

    private static Measured launch(String label, LocalRuntimeService.Choice choice, Path server,
            Map<String, String> environment, Path model, HardwareProfile hardware, ProcessRunner runner,
            HttpTransport http, boolean toolCall) throws Exception {
        System.out.println();
        System.out.println("=== " + label + " ===");
        System.out.println("choice: build " + choice.build().id() + ", GPU " + choice.useGpu() + ", device "
                + choice.deviceName().orElse("(llama.cpp's choice)") + ", layers "
                + (choice.gpuLayers().isPresent() ? choice.gpuLayers().getAsInt() : "auto") + ", notes "
                + choice.notes());
        LlamaServerSupervisor.Offload offload = LlamaServerSupervisor.Offload.NONE;
        if (choice.build().accelerator() != ModelCatalog.Accelerator.CPU) {
            if (choice.useGpu()) {
                List<LlamaStartup.Device> listed = LlamaServerSupervisor.listDevices(runner, server, environment,
                        Duration.ofSeconds(30));
                System.out.println("llama-server --list-devices: " + listed);
                List<String> notes = new ArrayList<>();
                Optional<LlamaStartup.Device> device = LocalRuntimeService.resolveDevice(choice, listed, notes);
                System.out.println("resolved device: " + device.map(d -> d.id() + " (" + d.name() + ")")
                        .orElse("llama.cpp's choice") + (notes.isEmpty() ? "" : " " + notes));
                offload = LlamaServerSupervisor.Offload.gpu(device.map(LlamaStartup.Device::id), choice.gpuLayers());
            } else {
                offload = LlamaServerSupervisor.Offload.PROCESSOR;
            }
        }
        LlamaServerSupervisor.Config config = LlamaServerSupervisor.Config.of(server, model, Optional.empty(),
                LocalRuntimeService.CONTEXT_TOKENS, hardware.logicalCores()).withEnvironment(environment)
                .withOffload(offload);
        System.out.println("command: " + String.join(" ", LlamaServerSupervisor.command(config, 0, config.threads()))
                .replace("--port 0", "--port <free>"));
        System.out.println("GPU memory before: " + nvidiaUsed(runner));
        LlamaServerSupervisor supervisor = new LlamaServerSupervisor(runner, http, config);
        CancelToken cancel = new CancelToken();
        long started = System.nanoTime();
        URI endpoint = supervisor.start(cancel);
        System.out.printf("ready: %s after %.1f s%n", endpoint, (System.nanoTime() - started) / 1e9);
        LlamaStartup startup = supervisor.startup().orElseThrow();
        System.out.println("startup log lines:");
        supervisor.stderr().lines().filter(line -> STARTUP_LINE.matcher(line).matches())
                .forEach(line -> System.out.println("  | " + line.strip()));
        System.out.println("parsed: " + startup.offloadLine());
        System.out.println("parsed: used " + startup.used() + ", model " + startup.modelMiB() + ", KV "
                + startup.kvMiB() + ", compute " + startup.computeMiB() + ", projected " + startup.projectedMiB()
                + " MiB of " + startup.freeAtFitMiB() + " MiB free, model name " + startup.modelName().orElse("?"));
        System.out.println("parsed: shortfall " + startup.shortfall().orElse("(none: every layer is on the GPU)"));
        ProcessHandle process = ProcessHandle.allProcesses().filter(p -> p.info().command()
                .map(c -> Path.of(c).equals(server.toAbsolutePath())).orElse(false)).findFirst().orElseThrow();
        System.out.println("process: pid " + process.pid() + ", parent " + process.parent().map(ProcessHandle::pid)
                .orElse(-1L) + " (this JVM is " + ProcessHandle.current().pid() + ")");
        System.out.println("GPU memory while running: " + nvidiaUsed(runner));
        System.out.println("its own GPU memory (Windows counter): " + processGpuMemory(runner, process.pid()));
        Optional<String> key = supervisor.apiKey();
        Benchmark.run(http, endpoint, key, Duration.ofMinutes(2), CancelToken.NONE);
        Benchmark.Result shortRun = Benchmark.run(http, endpoint, key, Duration.ofMinutes(2), CancelToken.NONE);
        System.out.println("benchmark: " + shortRun.summary());
        longPrompt(http, endpoint, key);
        Benchmark.Result longRun = longPrompt(http, endpoint, key);
        System.out.println("long prompt: " + longRun.summary());
        if (toolCall) {
            toolCall(http, endpoint, key);
            String said = supervisor.stderr();
            System.out.println("log holds the user's words: " + said.contains("Raise the shields")
                    + "; log holds the long prompt: " + said.contains("conduit junction"));
            System.out.println("a request without the key: HTTP " + unauthorised(http, endpoint));
        }
        long stopping = System.nanoTime();
        cancel.cancel();
        process.onExit().get(30, TimeUnit.SECONDS);
        for (int i = 0; i < 100 && supervisor.state() != LlamaServerSupervisor.State.STOPPED; i++) {
            Thread.sleep(20);
        }
        boolean left = ProcessHandle.allProcesses().anyMatch(p -> p.info().command()
                .map(c -> Path.of(c).equals(server.toAbsolutePath())).orElse(false));
        System.out.printf("stopped in %.2f s; alive %s; supervisor %s; any left %s; GPU memory after %s%n",
                (System.nanoTime() - stopping) / 1e9, process.isAlive(), supervisor.state(), left, nvidiaUsed(runner));
        if (process.isAlive() || left) {
            throw new IllegalStateException("llama-server survived its stop");
        }
        return new Measured(label, startup.offloadLine(), shortRun.summary(), longRun.summary());
    }

    private static Benchmark.Result longPrompt(HttpTransport http, URI endpoint, Optional<String> key)
            throws Exception {
        StringBuilder text = new StringBuilder();
        for (int section = 1; section <= 60; section++) {
            text.append("Section ").append(section).append(" reports reactor output nominal, shield emitter ")
                    .append(section).append(" at full charge, conduit junction ").append(section)
                    .append(" carrying rated load, and atmosphere in compartment ").append(section)
                    .append(" breathable. ");
        }
        text.append(" Summarise the ship status.");
        String body = JsonValue.object()
                .put("messages", JsonValue.array(List.of(
                        JsonValue.object().put("role", "system").put("content", "You are a starship computer.")
                                .build(),
                        JsonValue.object().put("role", "user").put("content", text.toString()).build())))
                .put("max_tokens", 64).put("temperature", 0L).put("stream", false).put("cache_prompt", false)
                .put("chat_template_kwargs", JsonValue.object().put("enable_thinking", false).build())
                .build().toJson();
        long started = System.nanoTime();
        String answer = post(http, endpoint, key, body);
        return Benchmark.parse(answer, Duration.ofNanos(System.nanoTime() - started));
    }

    private static void toolCall(HttpTransport http, URI endpoint, Optional<String> key) throws Exception {
        String body = "{\"messages\":[{\"role\":\"system\",\"content\":\"You are the ship computer. Act through the"
                + " tools you are given.\"},{\"role\":\"user\",\"content\":\"Raise the shields to full power.\"}],"
                + "\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"set_shields\",\"description\":\"Raise or"
                + " lower the ship's shields.\",\"parameters\":{\"type\":\"object\",\"properties\":{\"raised\":"
                + "{\"type\":\"boolean\",\"description\":\"true to raise them\"},\"power_percent\":{\"type\":"
                + "\"integer\",\"minimum\":0,\"maximum\":100}},\"required\":[\"raised\"]}}}],\"tool_choice\":\"auto\","
                + "\"max_tokens\":256,\"temperature\":0,\"stream\":false,"
                + "\"chat_template_kwargs\":{\"enable_thinking\":false}}";
        String answer = post(http, endpoint, key, body);
        JsonValue.Obj response = JsonParser.parseObject(answer, JsonParser.Limits.DOCUMENT);
        JsonValue.Obj choice = (JsonValue.Obj) ((JsonValue.Arr) response.get("choices").orElseThrow()).values().get(0);
        JsonValue.Obj message = (JsonValue.Obj) choice.get("message").orElseThrow();
        System.out.println("tool call: finish_reason " + choice.string("finish_reason").orElse("?") + ", message "
                + message.toJson());
        JsonValue.Arr calls = (JsonValue.Arr) message.get("tool_calls")
                .orElseThrow(() -> new IllegalStateException("no tool_calls in the answer: " + answer));
        JsonValue.Obj function = (JsonValue.Obj) ((JsonValue.Obj) calls.values().get(0)).get("function").orElseThrow();
        System.out.println("tool call: " + function.string("name").orElse("?") + " with arguments "
                + function.string("arguments").orElse("?"));
        if (!"set_shields".equals(function.string("name").orElse(""))) {
            throw new IllegalStateException("the model called another tool: " + function.toJson());
        }
    }

    private static int unauthorised(HttpTransport http, URI endpoint) throws Exception {
        try (HttpTransport.Response response = http.send(new HttpTransport.Request("POST",
                endpoint.resolve("chat/completions"), Map.of("Content-Type", "application/json"),
                Optional.of("{\"messages\":[]}".getBytes(StandardCharsets.UTF_8)), Duration.ofSeconds(10)))) {
            response.body().readAllBytes();
            return response.status();
        }
    }

    private static String post(HttpTransport http, URI endpoint, Optional<String> key, String body)
            throws IOException, InterruptedException {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        key.ifPresent(k -> headers.put("Authorization", "Bearer " + k));
        try (HttpTransport.Response response = http.send(new HttpTransport.Request("POST",
                endpoint.resolve("chat/completions"), headers, Optional.of(body.getBytes(StandardCharsets.UTF_8)),
                Duration.ofMinutes(3)))) {
            String text = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
            if (response.status() != 200) {
                throw new IOException("HTTP " + response.status() + ": " + text);
            }
            return text;
        }
    }

    private static String nvidiaUsed(ProcessRunner runner) throws InterruptedException {
        Optional<Path> smi = GpuProbe.Tools.find(Platform.current().orElseThrow(), System.getenv()).nvidiaSmi();
        if (smi.isEmpty()) {
            return "(no nvidia-smi)";
        }
        return capture(runner, List.of(smi.get().toString(), "--query-gpu=name,memory.used,memory.total",
                "--format=csv,noheader"), Optional.empty());
    }

    private static String processGpuMemory(ProcessRunner runner, long pid) throws InterruptedException {
        Optional<Path> powershell = GpuProbe.Tools.find(Platform.current().orElseThrow(), System.getenv())
                .powershell();
        if (powershell.isEmpty()) {
            return "(not Windows)";
        }
        String script = "(Get-Counter -Counter '\\GPU Process Memory(pid_" + pid + "*)\\Dedicated Usage'"
                + " -ErrorAction SilentlyContinue).CounterSamples | ForEach-Object { $_.InstanceName + ' = '"
                + " + [math]::Round($_.CookedValue / 1MB) + ' MiB dedicated' }";
        return capture(runner, GpuProbe.powershellCommand(powershell.get()),
                Optional.of(GpuProbe.powershellInput(script))).replace("\n", "; ");
    }

    private static String capture(ProcessRunner runner, List<String> command, Optional<byte[]> stdin)
            throws InterruptedException {
        try {
            ProcessRunner.Running running = runner.start(new ProcessRunner.Spec(command, Path.of("."), Map.of(),
                    stdin));
            Optional<Integer> exit = running.waitFor(30_000);
            if (exit.isEmpty()) {
                running.stop();
                return "(timed out)";
            }
            return running.stdout().strip().toLowerCase(Locale.ROOT).isEmpty() ? "(nothing)"
                    : running.stdout().strip();
        } catch (IOException failed) {
            return "(failed: " + failed.getMessage() + ")";
        }
    }
}
