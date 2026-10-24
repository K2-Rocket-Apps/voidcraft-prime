package dev.voidcraft.client.lumen.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProcessRunner;
import dev.voidcraft.client.lumen.runtime.HttpTransport;
import dev.voidcraft.client.lumen.runtime.ModelCatalog;
import dev.voidcraft.client.lumen.runtime.Platform;
import dev.voidcraft.client.lumen.runtime.SherpaFixture;
import dev.voidcraft.client.lumen.runtime.SherpaInstall;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
        return new LocalRuntimeService(gameDir, noProcesses, noNetwork);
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
    @DisplayName("a file already present at its published size drops out of the plan")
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
        runtime.shutdown();
    }
}
