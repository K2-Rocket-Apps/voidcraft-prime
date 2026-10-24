package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0136 D10: everything Lumen downloads lives under the game directory, one directory per build and model. */
class RuntimeLayoutTest {

    @TempDir
    Path game;

    @Test
    @DisplayName("the layout is bin/llama, bin/sherpa, models/<id>, voices and cache under voidcraft/lumen")
    void directories() throws Exception {
        RuntimeLayout layout = RuntimeLayout.under(game);
        Path root = game.toAbsolutePath().resolve("voidcraft").resolve("lumen");
        assertEquals(root, layout.root());
        assertEquals(root.resolve("bin/llama"), layout.llamaBin());
        assertEquals(root.resolve("bin/sherpa"), layout.sherpaBin());
        assertEquals(root.resolve("models/gemma-4-e2b"), layout.model(ModelCatalog.GEMMA_4_E2B));
        assertEquals(root.resolve("voices"), layout.voices());
        assertEquals(root.resolve("cache"), layout.cache());
        layout.createDirectories();
        for (Path dir : new Path[] {layout.llamaBin(), layout.sherpaBin(), layout.models(), layout.voices(),
                layout.cache()}) {
            assertTrue(Files.isDirectory(dir), dir.toString());
        }
    }

    @Test
    @DisplayName("a build unpacks into its own directory, and its programs and libraries are found inside it")
    void buildPaths() {
        RuntimeLayout layout = RuntimeLayout.under(game);
        Platform linux = new Platform(Platform.Os.LINUX, Platform.Arch.X64);
        ModelCatalog.RuntimeBuild llama = ModelCatalog.llamaBuild(linux, ModelCatalog.Accelerator.CPU).orElseThrow();
        assertEquals(layout.llamaBin().resolve("llama-b11840-linux-x64-cpu"), layout.build(llama));
        assertEquals(layout.build(llama).resolve("llama-b11840/llama-server"), layout.program(llama, "llama-server"));
        assertEquals(layout.build(llama).resolve("llama-b11840"), layout.libraries(llama));
        ModelCatalog.RuntimeBuild sherpa = ModelCatalog.sherpaBuild(linux).orElseThrow();
        assertEquals(layout.sherpaBin().resolve("sherpa-onnx-2.0.0-linux-x64"), layout.build(sherpa));
        assertEquals(layout.build(sherpa).resolve("sherpa_onnx/lib"), layout.libraries(sherpa));
        assertThrows(IllegalArgumentException.class, () -> layout.program(sherpa, "llama-server"));
    }

    @Test
    @DisplayName("a model id cannot name a directory outside models/")
    void idsStayInside() {
        RuntimeLayout layout = RuntimeLayout.under(game);
        assertThrows(IllegalArgumentException.class, () -> layout.model("../escape"));
        assertThrows(IllegalArgumentException.class, () -> layout.model("a/b"));
        assertThrows(IllegalArgumentException.class, () -> layout.model(""));
        assertThrows(IllegalArgumentException.class, () -> layout.model("Upper"));
    }
}
