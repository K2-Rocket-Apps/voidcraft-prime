package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0136 D10: every download is one pinned, hashed, licensed file, and the tier advice follows written rules. */
class ModelCatalogTest {

    private static final long GIB = 1L << 30;
    private static final Pattern PINNED_HF =
            Pattern.compile("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+");
    private static final Pattern PINNED_MODELSCOPE =
            Pattern.compile("https://www\\.modelscope\\.cn/models/pkufool/[^/]+/resolve/[0-9a-f]{40}/.+");

    private static final Platform LINUX = new Platform(Platform.Os.LINUX, Platform.Arch.X64);
    private static final Platform MAC_ARM = new Platform(Platform.Os.MACOS, Platform.Arch.ARM64);
    private static final Platform WINDOWS = new Platform(Platform.Os.WINDOWS, Platform.Arch.X64);

    @Test
    @DisplayName("each of the six platforms has a llama-server build that needs no GPU, and a sherpa-onnx build")
    void everyPlatformIsCovered() {
        for (Platform.Os os : Platform.Os.values()) {
            for (Platform.Arch arch : Platform.Arch.values()) {
                Platform platform = new Platform(os, arch);
                List<ModelCatalog.RuntimeBuild> llama = ModelCatalog.llamaBuilds(platform);
                assertFalse(llama.isEmpty(), platform.id());
                assertTrue(llama.get(0).accelerator() != ModelCatalog.Accelerator.VULKAN,
                        platform.id() + "'s first build runs without Vulkan");
                for (ModelCatalog.RuntimeBuild build : llama) {
                    String server = build.program("llama-server").orElseThrow();
                    assertTrue(server.endsWith(platform.executable("llama-server")), server);
                }
                ModelCatalog.RuntimeBuild sherpa = ModelCatalog.sherpaBuild(platform).orElseThrow();
                assertEquals(2, sherpa.archives().size(), "the programs' wheel and the libraries' wheel");
                // Issue #526: on Windows the libraries are loaded from beside the programs, where SherpaInstall puts
                // them; elsewhere from the core wheel's lib, through the loader's search path.
                assertEquals(os == Platform.Os.WINDOWS ? ModelCatalog.sherpaProgramDirectory(os) : "sherpa_onnx/lib",
                        sherpa.libraryDirectory(), platform.id());
                assertTrue(sherpa.program("sherpa-onnx-version").orElseThrow()
                        .startsWith(ModelCatalog.sherpaProgramDirectory(os) + "/"), platform.id());
                assertTrue(sherpa.program("sherpa-onnx-offline-tts").orElseThrow()
                        .endsWith(platform.executable("sherpa-onnx-offline-tts")));
                assertTrue(sherpa.program("sherpa-onnx-offline").isPresent());
            }
        }
        assertEquals(8, ModelCatalog.llamaBuilds().size());
        assertEquals(6, ModelCatalog.sherpaBuilds().size());
        assertEquals("llama-b11840/llama-server", ModelCatalog.llamaBuild(LINUX, ModelCatalog.Accelerator.CPU)
                .orElseThrow().programs().get("llama-server"));
        assertEquals("llama-server.exe",
                ModelCatalog.llamaBuild(WINDOWS, ModelCatalog.Accelerator.CPU).orElseThrow().programs()
                        .get("llama-server"), "the Windows zips have no top folder");
        assertTrue(ModelCatalog.sherpaBuild(WINDOWS).orElseThrow().program("sherpa-onnx-offline-tts").orElseThrow()
                .contains("/data/Scripts/"), "the Windows wheel keeps its programs under Scripts");
        assertEquals("sherpa_onnx_core-2.0.0.data/data/Scripts",
                ModelCatalog.sherpaCoreDataDirectory(Platform.Os.WINDOWS),
                "where the core wheel keeps the copy of its DLLs pip installs beside the programs");
        assertEquals("sherpa_onnx_core-2.0.0.dist-info/RECORD", ModelCatalog.sherpaCoreRecord());
    }

    @Test
    @DisplayName("every file is HTTPS from an allowed host, pinned to a release or a commit, hashed and licensed")
    void everyFileIsPinned() {
        Set<URI> urls = new HashSet<>();
        Set<String> hashes = new HashSet<>();
        for (ModelCatalog.CatalogFile file : allFiles()) {
            assertTrue(Downloader.allowedHost(file.host()), file.url().toString());
            assertTrue(file.sha256().matches("[0-9a-f]{64}"), file.fileName());
            assertTrue(file.sizeBytes() > 0, file.fileName());
            assertFalse(file.licence().isBlank());
            assertTrue(urls.add(file.url()), "one entry per URL: " + file.url());
            assertTrue(hashes.add(file.sha256()), "no two entries hash alike: " + file.fileName());
            String url = file.url().toString();
            if (file.host().equals("huggingface.co")) {
                assertTrue(PINNED_HF.matcher(url).matches(), "a model URL names its commit: " + url);
            } else if (file.host().equals("www.modelscope.cn")) {
                assertTrue(PINNED_MODELSCOPE.matcher(url).matches(), "a model URL names its commit: " + url);
                assertEquals("Apache-2.0", file.licence());
            } else if (file.host().equals("github.com")) {
                assertTrue(url.startsWith("https://github.com/ggml-org/llama.cpp/releases/download/b11840/"), url);
                assertEquals("MIT", file.licence());
            } else {
                assertEquals("files.pythonhosted.org", file.host());
                assertTrue(file.fileName().matches("sherpa_onnx_(bin|core)-2\\.0\\.0-py3-none-.+\\.whl"), url);
                assertEquals("Apache-2.0", file.licence());
            }
        }
        assertEquals(8 + 12 + 6 + 6 + 6 + 4, urls.size());
    }

    @Test
    @DisplayName("each Gemma tier names its weights and projector; only E2B and E4B hear audio locally")
    void gemmaTiers() {
        assertEquals(List.of(ModelCatalog.GEMMA_4_E2B, ModelCatalog.GEMMA_4_E4B, ModelCatalog.GEMMA_4_12B),
                ModelCatalog.languageModels());
        for (ModelCatalog.ModelEntry model : ModelCatalog.languageModels()) {
            assertEquals(ModelCatalog.Kind.LANGUAGE, model.kind());
            assertTrue(model.file(model.weightsFile().orElseThrow()).isPresent());
            assertTrue(model.file(model.projectorFile().orElseThrow()).orElseThrow().fileName().startsWith("mmproj"));
            assertTrue(model.imageInput());
            assertEquals(8_192, model.contextTokens());
            assertTrue(model.ramBytes() > model.downloadBytes(), model.id() + " needs more memory than its files");
        }
        assertTrue(ModelCatalog.GEMMA_4_E2B.audioInput());
        assertTrue(ModelCatalog.GEMMA_4_E4B.audioInput());
        assertFalse(ModelCatalog.GEMMA_4_12B.audioInput(), "llama.cpp lists Gemma 4 audio for E2B and E4B only");
        assertTrue(ModelCatalog.GEMMA_4_E2B.ramBytes() < ModelCatalog.GEMMA_4_E4B.ramBytes());
        assertTrue(ModelCatalog.GEMMA_4_E4B.ramBytes() < ModelCatalog.GEMMA_4_12B.ramBytes());
        assertEquals(ModelCatalog.Kind.SPEECH_SYNTHESIS, ModelCatalog.KOKORO.kind());
        assertEquals(ModelCatalog.Kind.SPEECH_RECOGNITION, ModelCatalog.MOONSHINE.kind());
        assertEquals(Optional.of(ModelCatalog.KOKORO), ModelCatalog.model("kokoro-multi-lang-v1_0"));
        assertEquals(687L, ModelCatalog.KOKORO.file("tokens.txt").orElseThrow().sizeBytes());
    }

    @Test
    @DisplayName("the wake word's model is the k2-fsa GigaSpeech KWS zipformer, and every sherpa build has its spotter")
    void wakeWordModel() {
        ModelCatalog.ModelEntry kws = ModelCatalog.KWS_GIGASPEECH;
        assertEquals(ModelCatalog.Kind.KEYWORD_SPOTTING, kws.kind());
        assertEquals(Optional.of(kws), ModelCatalog.model("kws-zipformer-gigaspeech-3.3m"));
        assertEquals(List.of("encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                "decoder-epoch-12-avg-2-chunk-16-left-64.onnx", "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                "tokens.txt"), kws.files().stream().map(ModelCatalog.CatalogFile::fileName).toList());
        // The hashes the GitHub release archive's own copies have (checked 2026-10-24).
        assertEquals("1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678",
                kws.file("encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx").orElseThrow().sha256());
        assertTrue(kws.downloadBytes() < 7L << 20, "a small download: " + kws.downloadBytes());
        assertTrue(kws.weightsFile().isEmpty());
        for (ModelCatalog.RuntimeBuild build : ModelCatalog.sherpaBuilds()) {
            String spotter = build.program("sherpa-onnx-keyword-spotter").orElseThrow();
            assertTrue(spotter.endsWith(build.platform().executable("sherpa-onnx-keyword-spotter")), spotter);
            assertEquals(build.program("sherpa-onnx-offline").orElseThrow().replace("sherpa-onnx-offline",
                    "sherpa-onnx-keyword-spotter"), spotter, "beside the recognizer, from the same wheel");
        }
    }

    @Test
    @DisplayName("a catalog file must be HTTPS, end with its own name, carry no query and a lower-case hash")
    void catalogFileValidation() {
        String sha = "a".repeat(64);
        URI good = URI.create("https://huggingface.co/a/b/resolve/" + "0".repeat(40) + "/x.bin");
        new ModelCatalog.CatalogFile("x.bin", good, 1, sha, "MIT");
        assertThrows(IllegalArgumentException.class, () -> new ModelCatalog.CatalogFile("x.bin",
                URI.create("http://huggingface.co/a/x.bin"), 1, sha, "MIT"));
        assertThrows(IllegalArgumentException.class, () -> new ModelCatalog.CatalogFile("x.bin",
                URI.create("https://huggingface.co/a/x.bin?download=1"), 1, sha, "MIT"));
        assertThrows(IllegalArgumentException.class, () -> new ModelCatalog.CatalogFile("y.bin", good, 1, sha, "MIT"));
        assertThrows(IllegalArgumentException.class, () -> new ModelCatalog.CatalogFile("../x.bin",
                URI.create("https://huggingface.co/a/../x.bin"), 1, sha, "MIT"));
        assertThrows(IllegalArgumentException.class, () -> new ModelCatalog.CatalogFile("x.bin", good, 1,
                "A".repeat(64), "MIT"));
        assertThrows(IllegalArgumentException.class, () -> new ModelCatalog.CatalogFile("x.bin", good, 0, sha, "MIT"));
        assertThrows(IllegalArgumentException.class, () -> new ModelCatalog.CatalogFile("x.bin", good, 1, sha, " "));
    }

    // --------------------------------------------------------------------------------------------------------------
    // Recommendation
    // --------------------------------------------------------------------------------------------------------------

    private static HardwareProfile machine(Platform platform, int cores, long totalGib, long heapGib,
            Optional<HardwareProfile.Gpu> gpu) {
        return new HardwareProfile(Optional.of(platform), cores, OptionalLong.of(totalGib * GIB),
                OptionalLong.of(totalGib * GIB * 3 / 4), OptionalLong.of(500 * GIB), heapGib * GIB, gpu);
    }

    private static Optional<HardwareProfile.Gpu> nvidia() {
        return Optional.of(new HardwareProfile.Gpu(HardwareProfile.GpuVendor.NVIDIA, "NVIDIA GeForce RTX 4070",
                OptionalLong.empty(), false));
    }

    private static Optional<HardwareProfile.Gpu> apple(long totalGib) {
        return Optional.of(new HardwareProfile.Gpu(HardwareProfile.GpuVendor.APPLE, "Apple silicon (Metal)",
                OptionalLong.of(totalGib * GIB), true));
    }

    private static ModelCatalog.ModelEntry chosen(HardwareProfile hardware) {
        Recommendation recommendation = ModelCatalog.recommend(hardware);
        assertEquals(Recommendation.Verdict.RECOMMENDED, recommendation.verdict(), recommendation.reasons().toString());
        return recommendation.model().orElseThrow();
    }

    @Test
    @DisplayName("8 and 12 GiB machines are advised against local inference, and told why")
    void smallMachinesAreAdvisedAgainst() {
        for (long total : new long[] {8, 12}) {
            Recommendation advice = ModelCatalog.recommend(machine(LINUX, 8, total, 4, Optional.empty()));
            assertEquals(Recommendation.Verdict.NOT_ADVISED, advice.verdict());
            assertTrue(advice.model().isEmpty());
            assertTrue(advice.build().isPresent(), "the player may still try a model on the processor build");
            assertTrue(advice.reasons().stream().anyMatch(r -> r.contains("cloud provider")),
                    advice.reasons().toString());
        }
    }

    @Test
    @DisplayName("16 GiB gets E2B; 32 GiB gets E4B with six processors, E2B with four")
    void tiersFollowMemoryAndProcessors() {
        assertEquals(ModelCatalog.GEMMA_4_E2B, chosen(machine(LINUX, 8, 16, 4, Optional.empty())));
        assertEquals(ModelCatalog.GEMMA_4_E4B, chosen(machine(LINUX, 8, 32, 4, Optional.empty())));
        assertEquals(ModelCatalog.GEMMA_4_E2B, chosen(machine(LINUX, 4, 32, 4, Optional.empty())),
                "four processors would make E4B slow");
        assertEquals(ModelCatalog.GEMMA_4_E4B, chosen(machine(LINUX, 16, 64, 4, Optional.empty())),
                "without a GPU 12B is not suggested, however much memory there is");
    }

    @Test
    @DisplayName("a large game heap is planned around, not into")
    void theGameHeapCounts() {
        assertEquals(ModelCatalog.GEMMA_4_E4B, chosen(machine(LINUX, 8, 24, 4, Optional.empty())));
        assertEquals(ModelCatalog.GEMMA_4_E2B, chosen(machine(LINUX, 8, 24, 12, Optional.empty())));
        assertEquals(Recommendation.Verdict.NOT_ADVISED,
                ModelCatalog.recommend(machine(LINUX, 8, 16, 8, Optional.empty())).verdict());
    }

    @Test
    @DisplayName("12B needs a GPU to carry it: Apple silicon with 32 GiB, or a GPU with 10 GiB of its own")
    void twelveNeedsAGpu() {
        Recommendation mac = ModelCatalog.recommend(machine(MAC_ARM, 10, 36, 4, apple(36)));
        assertEquals(ModelCatalog.GEMMA_4_12B, mac.model().orElseThrow());
        assertEquals(ModelCatalog.Accelerator.METAL, mac.build().orElseThrow().accelerator());
        assertEquals(ModelCatalog.GEMMA_4_E4B, chosen(machine(MAC_ARM, 8, 24, 4, apple(24))));
        Optional<HardwareProfile.Gpu> radeon = Optional.of(new HardwareProfile.Gpu(HardwareProfile.GpuVendor.AMD,
                "AMD GPU", OptionalLong.of(16 * GIB), false));
        Recommendation amd = ModelCatalog.recommend(machine(LINUX, 8, 48, 4, radeon));
        assertEquals(ModelCatalog.GEMMA_4_12B, amd.model().orElseThrow());
        assertEquals(ModelCatalog.Accelerator.VULKAN, amd.build().orElseThrow().accelerator());
        Recommendation unknownVram = ModelCatalog.recommend(machine(WINDOWS, 8, 64, 4, nvidia()));
        assertEquals(ModelCatalog.GEMMA_4_E4B, unknownVram.model().orElseThrow(),
                "a GPU whose memory is unknown is not trusted with 12B");
        assertEquals(ModelCatalog.Accelerator.VULKAN, unknownVram.build().orElseThrow().accelerator());
        assertEquals(ModelCatalog.GEMMA_4_E4B, chosen(machine(WINDOWS, 4, 32, 4, nvidia())),
                "a GPU stands in for the processors E4B would otherwise want");
    }

    @Test
    @DisplayName("an integrated AMD adapter keeps the processor build")
    void apuKeepsCpuBuild() {
        Optional<HardwareProfile.Gpu> apu = Optional.of(new HardwareProfile.Gpu(HardwareProfile.GpuVendor.AMD,
                "AMD GPU", OptionalLong.of(512L << 20), false));
        Recommendation advice = ModelCatalog.recommend(machine(LINUX, 8, 16, 4, apu));
        assertEquals(ModelCatalog.Accelerator.CPU, advice.build().orElseThrow().accelerator());
    }

    @Test
    @DisplayName("too few processors, unknown memory and an unsupported platform each say why")
    void otherRefusals() {
        Recommendation two = ModelCatalog.recommend(machine(LINUX, 2, 32, 4, Optional.empty()));
        assertEquals(Recommendation.Verdict.NOT_ADVISED, two.verdict());
        assertEquals(1, two.threads());
        HardwareProfile unknown = new HardwareProfile(Optional.of(LINUX), 8, OptionalLong.empty(), OptionalLong.empty(),
                OptionalLong.empty(), 4 * GIB, Optional.empty());
        assertEquals(Recommendation.Verdict.NOT_ADVISED, ModelCatalog.recommend(unknown).verdict());
        HardwareProfile unsupported = new HardwareProfile(Optional.empty(), 8, OptionalLong.of(64 * GIB),
                OptionalLong.empty(), OptionalLong.empty(), 4 * GIB, Optional.empty());
        Recommendation none = ModelCatalog.recommend(unsupported);
        assertEquals(Recommendation.Verdict.NO_BUILD_FOR_PLATFORM, none.verdict());
        assertTrue(none.build().isEmpty());
        assertTrue(none.headline().contains("No local runtime"));
    }

    @Test
    @DisplayName("memory free now and free disk add notes without changing the tier")
    void notesDoNotGate() {
        HardwareProfile busy = new HardwareProfile(Optional.of(LINUX), 8, OptionalLong.of(32 * GIB),
                OptionalLong.of(2 * GIB), OptionalLong.of(3 * GIB), 4 * GIB, Optional.empty());
        Recommendation advice = ModelCatalog.recommend(busy);
        assertEquals(ModelCatalog.GEMMA_4_E4B, advice.model().orElseThrow());
        assertTrue(advice.reasons().stream().anyMatch(r -> r.contains("free right now")), advice.reasons().toString());
        assertTrue(advice.reasons().stream().anyMatch(r -> r.contains("The download needs")),
                advice.reasons().toString());
        assertEquals(6, advice.threads(), "eight processors less the game's two");
        assertTrue(advice.headline().startsWith("Suggested: Gemma 4 E4B"), advice.headline());
    }

    private static List<ModelCatalog.CatalogFile> allFiles() {
        List<ModelCatalog.CatalogFile> files = new ArrayList<>();
        ModelCatalog.llamaBuilds().forEach(b -> files.addAll(b.archives()));
        ModelCatalog.sherpaBuilds().forEach(b -> files.addAll(b.archives()));
        ModelCatalog.models().forEach(m -> files.addAll(m.files()));
        return files;
    }
}
