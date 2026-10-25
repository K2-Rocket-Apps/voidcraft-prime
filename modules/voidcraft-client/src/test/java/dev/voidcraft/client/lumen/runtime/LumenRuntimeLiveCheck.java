package dev.voidcraft.client.lumen.runtime;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.SystemProcessRunner;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The live checks of the local runtime (ADR-0136 D10) against real binaries, real models and the real network. It is a
 * program, not a test: {@code ./gradlew test} never runs it, because it needs a 3.4 GB model, minutes of processor
 * time and an internet connection. Run it with the test classes on the class path:
 * <pre>
 *   java -cp &lt;client classes&gt;:&lt;test classes&gt;:&lt;voidcraft-model classes&gt; \
 *       dev.voidcraft.client.lumen.runtime.LumenRuntimeLiveCheck llama &lt;llama-server&gt; &lt;gguf&gt; &lt;mmproj&gt;
 *   ... LumenRuntimeLiveCheck download &lt;empty directory&gt;
 *   ... LumenRuntimeLiveCheck extract &lt;llama tarball&gt; &lt;sherpa bin wheel&gt; &lt;sherpa core wheel&gt;
 *       &lt;empty dir&gt;
 *   ... LumenRuntimeLiveCheck scan &lt;any directory&gt;
 *   ... LumenRuntimeLiveCheck gpu &lt;empty game dir&gt; &lt;Gemma 4 E4B gguf&gt;
 *       [&lt;processor build's llama-server&gt;]
 * </pre>
 * {@code scan} lists this machine's graphics adapters with the real helpers and prints the recommendation;
 * {@code gpu} is {@link LumenGpuLiveCheck}: the Vulkan build downloaded through the service's approved plan, and
 * {@code llama-server} started on the recommended GPU, on an integrated GPU by name, and on the processor, each read
 * back from its startup log and timed (Windows separates paths on the class path with {@code ;}).
 * Each prints what it did and exits non-zero when a check fails.
 */
public final class LumenRuntimeLiveCheck {

    private LumenRuntimeLiveCheck() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            throw new IllegalArgumentException("llama | download | extract | scan | gpu");
        }
        switch (args[0]) {
            case "llama" -> llama(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
            case "download" -> download(Path.of(args[1]));
            case "extract" -> extract(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]), Path.of(args[4]));
            case "scan" -> scan(Path.of(args[1]));
            case "gpu" -> LumenGpuLiveCheck.run(Path.of(args[1]), Path.of(args[2]),
                    args.length > 3 ? Optional.of(Path.of(args[3])) : Optional.empty());
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    /**
     * Scans this machine's graphics adapters with the real helpers and prints what the recommendation makes of them.
     *
     * @param dataDir where the Lumen data directory would be
     * @return the scanned machine
     */
    static HardwareProfile scan(Path dataDir) {
        Platform platform = Platform.current().orElseThrow();
        GpuProbe.Tools tools = GpuProbe.Tools.find(platform, System.getenv());
        System.out.println("tools: powershell " + tools.powershell().map(Path::toString).orElse("-") + ", nvidia-smi "
                + tools.nvidiaSmi().map(Path::toString).orElse("-") + ", vulkaninfo "
                + tools.vulkaninfo().map(Path::toString).orElse("-"));
        long started = System.nanoTime();
        HardwareProfile hardware = GpuProbe.scan(HardwareProfile.probe(dataDir), new SystemProcessRunner(), tools);
        System.out.printf("scan took %.2f s%n", (System.nanoTime() - started) / 1e9);
        System.out.println("hardware: " + hardware.summary());
        for (HardwareProfile.Gpu gpu : hardware.gpus()) {
            System.out.println("  adapter: " + gpu);
        }
        hardware.scan().notes().forEach(note -> System.out.println("  scan: " + note));
        Recommendation advice = ModelCatalog.recommend(hardware);
        System.out.println("recommendation: " + advice.headline());
        advice.reasons().forEach(reason -> System.out.println("  - " + reason));
        advice.adapters().forEach(verdict -> System.out.println("  * " + verdict.line()));
        return hardware;
    }

    private static void llama(Path server, Path model, Path projector) throws Exception {
        HardwareProfile hardware = HardwareProfile.probe(server.getParent());
        System.out.println("hardware: " + hardware.summary());
        Recommendation advice = ModelCatalog.recommend(hardware);
        System.out.println("recommendation: " + advice.headline());
        advice.reasons().forEach(reason -> System.out.println("  - " + reason));
        Platform platform = Platform.current().orElseThrow();
        LlamaServerSupervisor.Config config = LlamaServerSupervisor.Config.of(server, model, Optional.of(projector),
                8_192, hardware.logicalCores()).withEnvironment(platform.libraryEnvironment(server.getParent()));
        System.out.println("command: " + String.join(" ", LlamaServerSupervisor.command(config, 0,
                config.threads())).replace("--port 0", "--port <free>"));
        LlamaServerSupervisor supervisor = new LlamaServerSupervisor(new SystemProcessRunner(),
                HttpTransport.system(), config);
        CancelToken cancel = new CancelToken();
        long started = System.nanoTime();
        URI endpoint = supervisor.start(cancel);
        System.out.printf("ready: %s after %.1f s, state %s, threads %d%n", endpoint,
                (System.nanoTime() - started) / 1e9, supervisor.state(), supervisor.threads());
        List<ProcessHandle> servers = ProcessHandle.allProcesses()
                .filter(p -> p.info().command().map(c -> c.equals(server.toAbsolutePath().toString())).orElse(false))
                .toList();
        if (servers.size() != 1) {
            throw new IllegalStateException("expected one llama-server process, found " + servers.size());
        }
        ProcessHandle process = servers.get(0);
        System.out.println("process: pid " + process.pid() + ", parent " + process.parent().map(ProcessHandle::pid)
                .orElse(-1L) + " (this JVM is " + ProcessHandle.current().pid() + ")");
        System.out.println("memory: " + residentMemory(process.pid()));
        Benchmark.Result result = Benchmark.run(HttpTransport.system(), endpoint, Duration.ofMinutes(2),
                CancelToken.NONE);
        System.out.println("benchmark: " + result.summary());
        Benchmark.Result second = Benchmark.run(HttpTransport.system(), endpoint, Duration.ofMinutes(2),
                CancelToken.NONE);
        System.out.println("benchmark again: " + second.summary());
        System.out.println("memory after benchmark: " + residentMemory(process.pid()));
        System.out.println("stderr bounded to " + supervisor.stderr().length() + " characters");
        long stopping = System.nanoTime();
        cancel.cancel();
        process.onExit().get();
        System.out.printf("stopped by cancel in %.2f s; process alive: %s; supervisor state: %s%n",
                (System.nanoTime() - stopping) / 1e9, process.isAlive(), awaitStopped(supervisor));
        boolean any = ProcessHandle.allProcesses()
                .anyMatch(p -> p.info().command().map(c -> c.equals(server.toAbsolutePath().toString())).orElse(false));
        System.out.println("any llama-server left: " + any);
        if (process.isAlive() || any) {
            throw new IllegalStateException("llama-server survived its stop");
        }
    }

    private static LlamaServerSupervisor.State awaitStopped(LlamaServerSupervisor supervisor)
            throws InterruptedException {
        for (int i = 0; i < 100 && supervisor.state() != LlamaServerSupervisor.State.STOPPED; i++) {
            Thread.sleep(20);
        }
        return supervisor.state();
    }

    private static String residentMemory(long pid) {
        try {
            return Files.readAllLines(Path.of("/proc", Long.toString(pid), "status"), StandardCharsets.US_ASCII)
                    .stream().filter(l -> l.startsWith("VmRSS") || l.startsWith("VmHWM"))
                    .map(l -> l.replaceAll("\\s+", " ")).reduce((a, b) -> a + "; " + b).orElse("?");
        } catch (IOException unreadable) {
            return "unreadable: " + unreadable.getMessage();
        }
    }

    private static void download(Path directory) throws Exception {
        Downloader downloader = new Downloader(HttpTransport.system());
        List<Downloader.Wanted> small = List.of(
                new Downloader.Wanted(ModelCatalog.KOKORO.file("tokens.txt").orElseThrow(),
                        directory.resolve("kokoro")),
                new Downloader.Wanted(ModelCatalog.MOONSHINE.file("LICENSE").orElseThrow(),
                        directory.resolve("moonshine")));
        // With -Dlumen.live.cdn=true, two files whose sources redirect to another host are added: an LFS file Hugging
        // Face serves from its content-delivery hosts, and the smallest llama.cpp release archive (12 MB).
        List<Downloader.Wanted> chosen = small;
        if (Boolean.getBoolean("lumen.live.cdn")) {
            Platform macX64 = new Platform(Platform.Os.MACOS, Platform.Arch.X64);
            chosen = List.of(small.get(0), small.get(1),
                    new Downloader.Wanted(ModelCatalog.KOKORO.file("lexicon-us-en.txt").orElseThrow(),
                            directory.resolve("kokoro")),
                    new Downloader.Wanted(ModelCatalog.llamaBuild(macX64, ModelCatalog.Accelerator.CPU).orElseThrow()
                            .archives().get(0), directory.resolve("cache")));
        }
        DownloadPlan plan = downloader.plan(chosen, CancelToken.NONE);
        System.out.println("plan (fingerprint " + plan.fingerprint().substring(0, 16) + "...):");
        plan.describe().forEach(line -> System.out.println("  " + line));
        List<Downloader.Fetched> fetched = downloader.download(plan, plan.approve(), new Downloader.Listener() {
            @Override
            public void started(DownloadPlan.Item item, int index, int count) {
                System.out.println("fetching " + (index + 1) + "/" + count + ": " + item.file().fileName());
            }

            @Override
            public void redirected(DownloadPlan.Item item, String fromHost, String toHost) {
                System.out.println("  redirect " + fromHost + " -> " + toHost
                        + (Downloader.allowedHost(toHost) ? " (allowed)" : " (REFUSED)"));
            }
        }, CancelToken.NONE);
        for (Downloader.Fetched one : fetched) {
            Path target = one.item().target();
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(target)));
            System.out.printf("verified %s: %d bytes in %d ms, hosts %s, sha256 %s (catalog %s), .part left: %s%n",
                    target.getFileName(), one.bytes(), one.elapsed().toMillis(), one.hosts(), sha,
                    sha.equals(one.item().file().sha256()) ? "matches" : "DIFFERS",
                    Files.exists(target.resolveSibling(target.getFileName() + ".part")));
        }
        DownloadPlan again = downloader.plan(chosen, CancelToken.NONE);
        System.out.println("planned again: " + again.toFetch().size() + " to fetch, " + again.present().size()
                + " present and verified");
    }

    private static void extract(Path llama, Path sherpaBin, Path sherpaCore, Path directory) throws Exception {
        ProcessRunner runner = new SystemProcessRunner();
        Platform platform = Platform.current().orElseThrow();
        Path llamaRoot = directory.resolve("llama");
        Archives.Extraction unpacked = Archives.extract(llama, llamaRoot);
        System.out.println("llama: " + unpacked);
        // The catalog says where this platform's archive keeps llama-server: in a top folder in the tarballs, at the
        // root of the Windows zips.
        Path server = llamaRoot.resolve(ModelCatalog.llamaBuilds(platform).get(0).program("llama-server")
                .orElseThrow());
        System.out.println("llama-server executable: " + Files.isExecutable(server));
        print("llama-server --version", runner.start(new ProcessRunner.Spec(List.of(server.toString(), "--version"),
                llamaRoot, Map.of(), Optional.empty())));

        // sherpa-onnx as Lumen installs it: both wheels unpacked, then pip's merge (Issue #526), then the programs run
        // with exactly the environment the voice gives them (on Windows none: the libraries are beside them).
        ModelCatalog.RuntimeBuild build = ModelCatalog.sherpaBuild(platform).orElseThrow();
        Path sherpaRoot = directory.resolve("sherpa");
        System.out.println("sherpa bin: " + Archives.extract(sherpaBin, sherpaRoot));
        System.out.println("sherpa core: " + Archives.extract(sherpaCore, sherpaRoot));
        System.out.println("sherpa install: " + SherpaInstall.prepare(build, sherpaRoot));
        Map<String, String> libraries = platform.os() == Platform.Os.WINDOWS ? Map.of()
                : platform.libraryEnvironment(sherpaRoot.resolve(build.libraryDirectory()));
        Path version = sherpaRoot.resolve(build.program("sherpa-onnx-version").orElseThrow());
        Path tts = sherpaRoot.resolve(build.program("sherpa-onnx-offline-tts").orElseThrow());
        print("sherpa-onnx-version", runner.start(new ProcessRunner.Spec(List.of(version.toString()), sherpaRoot,
                libraries, Optional.empty())));
        print("sherpa-onnx-offline-tts --help", runner.start(new ProcessRunner.Spec(List.of(tts.toString(), "--help"),
                sherpaRoot, libraries, Optional.empty())));
    }

    private static void print(String what, ProcessRunner.Running running) throws InterruptedException {
        Optional<Integer> exit = running.waitFor(60_000);
        String out = (running.stdout() + running.stderr()).strip();
        List<String> lines = out.lines().toList();
        System.out.println(what + ": exit " + exit.map(String::valueOf).orElse("(still running)") + ", "
                + lines.size() + " lines");
        lines.stream().limit(4).forEach(line -> System.out.println("  | " + line));
    }
}
