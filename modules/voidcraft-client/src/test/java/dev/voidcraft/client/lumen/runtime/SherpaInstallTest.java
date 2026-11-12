package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #526: an unpacked sherpa-onnx build is finished the way pip would finish it, so Windows loads sherpa-onnx's
 * own onnxruntime.dll from beside the programs instead of Windows ML's older one from System32.
 */
class SherpaInstallTest {

    private static final ModelCatalog.RuntimeBuild WINDOWS = ModelCatalog.sherpaBuild(
            new Platform(Platform.Os.WINDOWS, Platform.Arch.X64)).orElseThrow();
    private static final ModelCatalog.RuntimeBuild LINUX = ModelCatalog.sherpaBuild(
            new Platform(Platform.Os.LINUX, Platform.Arch.X64)).orElseThrow();

    @TempDir
    Path build;

    private Path programs() {
        return build.resolve(ModelCatalog.sherpaProgramDirectory(Platform.Os.WINDOWS));
    }

    @Test
    @DisplayName("an install unpacked the old way is repaired in place, from its own files, and then left alone")
    void repairsTheOldLayout() throws IOException {
        SherpaFixture.unpacked(WINDOWS, build);
        assertFalse(SherpaInstall.ready(WINDOWS, build), "the libraries are not beside the programs yet");
        assertTrue(SherpaInstall.installed(WINDOWS, build), "but nothing needs downloading to put them there");

        SherpaInstall.Report repaired = SherpaInstall.prepare(WINDOWS, build);
        assertEquals(SherpaInstall.State.REPAIRED, repaired.state());
        assertEquals(SherpaFixture.LIBRARIES, repaired.copied());
        assertTrue(repaired.detail().contains("System32"), repaired.detail());
        Path core = build.resolve(ModelCatalog.sherpaCoreDataDirectory(Platform.Os.WINDOWS));
        for (String library : SherpaFixture.LIBRARIES) {
            assertArrayEquals(Files.readAllBytes(core.resolve(library)), Files.readAllBytes(programs()
                    .resolve(library)), library);
        }
        assertEquals(List.of(), partials(), "no partial copy is left");
        assertFalse(Files.exists(programs().resolve("sherpa-onnx-c-api.lib")), "import libraries are not needed");
        assertTrue(SherpaInstall.ready(WINDOWS, build));

        SherpaInstall.Report again = SherpaInstall.prepare(WINDOWS, build);
        assertEquals(SherpaInstall.State.READY, again.state());
        assertEquals(List.of(), again.copied());
    }

    @Test
    @DisplayName("two preparations of one build at once take turns: neither sees the other's half-written copy")
    void preparationsTakeTurns() throws Exception {
        SherpaFixture.unpacked(WINDOWS, build);
        java.util.concurrent.ExecutorService two = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                for (String library : SherpaFixture.LIBRARIES) {
                    Files.deleteIfExists(programs().resolve(library));
                }
                java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
                List<java.util.concurrent.Future<SherpaInstall.Report>> both = new java.util.ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    both.add(two.submit(() -> {
                        go.await();
                        return SherpaInstall.prepare(WINDOWS, build);
                    }));
                }
                go.countDown();
                List<SherpaInstall.State> states = new java.util.ArrayList<>();
                for (java.util.concurrent.Future<SherpaInstall.Report> one : both) {
                    states.add(one.get(30, java.util.concurrent.TimeUnit.SECONDS).state());
                }
                states.sort(null);
                assertEquals(List.of(SherpaInstall.State.READY, SherpaInstall.State.REPAIRED), states,
                        "one copied, the other found it done");
                assertTrue(SherpaInstall.ready(WINDOWS, build));
                assertEquals(List.of(), partials());
            }
        } finally {
            two.shutdownNow();
        }
        assertTrue(SherpaInstall.lock(build) == SherpaInstall.lock(build.resolve("x").resolve("..")),
                "one lock a directory, however it is spelt");
    }

    private List<String> partials() throws IOException {
        try (var files = Files.list(programs())) {
            return files.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".part")).toList();
        }
    }

    @Test
    @DisplayName("a library beside the programs that differs from its record is replaced with the recorded one")
    void replacesAWrongCopy() throws IOException {
        SherpaFixture.unpacked(WINDOWS, build);
        SherpaInstall.prepare(WINDOWS, build);
        Files.writeString(programs().resolve("onnxruntime.dll"), "an older onnxruntime", StandardCharsets.UTF_8);
        SherpaInstall.Report repaired = SherpaInstall.prepare(WINDOWS, build);
        assertEquals(List.of("onnxruntime.dll"), repaired.copied());
        assertEquals("the library onnxruntime.dll", Files.readString(programs().resolve("onnxruntime.dll")));
    }

    @Test
    @DisplayName("a library that does not match the wheel's record is refused, and nothing is copied for it")
    void refusesADamagedLibrary() throws IOException {
        SherpaFixture.unpacked(WINDOWS, build);
        Path core = build.resolve(ModelCatalog.sherpaCoreDataDirectory(Platform.Os.WINDOWS));
        Files.writeString(core.resolve("onnxruntime.dll"), "the library onnxruntime.dlX", StandardCharsets.UTF_8);
        IOException refused = assertThrows(IOException.class, () -> SherpaInstall.prepare(WINDOWS, build));
        assertTrue(refused.getMessage().contains("does not match the sherpa-onnx-core wheel's record"),
                refused.getMessage());
        assertFalse(Files.exists(programs().resolve("onnxruntime.dll")));
    }

    @Test
    @DisplayName("the wheel's two copies of a library must be the same library")
    void refusesTwinsThatDiffer() throws IOException {
        SherpaFixture.unpacked(WINDOWS, build);
        Files.writeString(build.resolve("sherpa_onnx").resolve("lib").resolve("sherpa-onnx-c-api.dll"), "other",
                StandardCharsets.UTF_8);
        IOException refused = assertThrows(IOException.class, () -> SherpaInstall.prepare(WINDOWS, build));
        assertTrue(refused.getMessage().contains("which the wheel says are the same library"), refused.getMessage());
    }

    @Test
    @DisplayName("without the core wheel's record or its libraries, the build is missing and must be downloaded")
    void missingPartsNeedADownload() throws IOException {
        SherpaFixture.unpacked(WINDOWS, build);
        Files.delete(build.resolve(ModelCatalog.sherpaCoreRecord()));
        assertFalse(SherpaInstall.installed(WINDOWS, build));
        assertEquals(SherpaInstall.State.MISSING, SherpaInstall.prepare(WINDOWS, build).state());

        Path other = build.resolve("other");
        SherpaFixture.unpacked(WINDOWS, other);
        Files.delete(other.resolve(ModelCatalog.sherpaCoreDataDirectory(Platform.Os.WINDOWS))
                .resolve("sherpa-onnx-cxx-api.dll"));
        assertFalse(SherpaInstall.installed(WINDOWS, other));
        SherpaInstall.Report missing = SherpaInstall.prepare(WINDOWS, other);
        assertEquals(SherpaInstall.State.MISSING, missing.state());
        assertTrue(missing.detail().contains("sherpa-onnx-cxx-api.dll"), missing.detail());

        Path noPrograms = build.resolve("none");
        Files.createDirectories(noPrograms);
        assertFalse(SherpaInstall.installed(WINDOWS, noPrograms));
        assertEquals(SherpaInstall.State.MISSING, SherpaInstall.prepare(WINDOWS, noPrograms).state());
    }

    @Test
    @DisplayName("on Linux nothing is moved: the loader finds sherpa_onnx/lib through its search path")
    void linuxIsLeftAsUnpacked() throws IOException {
        SherpaFixture.unpacked(LINUX, build);
        assertTrue(SherpaInstall.ready(LINUX, build));
        SherpaInstall.Report report = SherpaInstall.prepare(LINUX, build);
        assertEquals(SherpaInstall.State.READY, report.state());
        assertEquals(List.of(), report.copied());
        Path linuxPrograms = build.resolve(ModelCatalog.sherpaProgramDirectory(Platform.Os.LINUX));
        assertFalse(Files.exists(linuxPrograms.resolve("onnxruntime.dll")));
    }

    @Test
    @DisplayName("a wheel's record is read for the libraries directly in one folder, its hashes decoded to hex")
    void readsTheRecord() {
        String folder = "pkg-1.0.data/data/Scripts";
        String record = String.join("\n",
                folder + "/onnxruntime.dll,sha256=f2b5OaiBuvT0aiIWSWeY7fShQph4tkbRJnSqYvJ9iiU,17799168",
                folder + "/sherpa-onnx-c-api.lib,sha256=7fS3gNCrTwMg0hD5z8fpbgHZsNvucjR0b2y2tCIGWZc,59356",
                folder + "/nested/other.dll,sha256=7fS3gNCrTwMg0hD5z8fpbgHZsNvucjR0b2y2tCIGWZc,1",
                "sherpa_onnx/lib/onnxruntime.dll,sha256=f2b5OaiBuvT0aiIWSWeY7fShQph4tkbRJnSqYvJ9iiU,17799168",
                "pkg-1.0.dist-info/RECORD,,");
        List<SherpaInstall.Library> libraries = SherpaInstall.parseRecord(record, folder);
        // The hash of the real onnxruntime.dll 1.28.2 in the 2.0.0 win_amd64 core wheel, as Get-FileHash printed it.
        assertEquals(List.of(new SherpaInstall.Library("onnxruntime.dll", 17_799_168L,
                "7f66f939a881baf4f46a2216496798edf4a1429878b646d12674aa62f27d8a25")), libraries);
    }
}
